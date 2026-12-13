package com.jclinical.automation.domain.telegram;

import com.jclinical.core.security.ClinicAccessDeniedException;
import com.jclinical.core.security.StaffPermission;
import com.jclinical.core.security.StaffPermissionCheckerPort;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.UUID;
import java.util.function.Supplier;

/** Administra las credenciales y el webhook de Telegram con permiso por clínica. */
public class TelegramSettingsService {
    private final TelegramSettingsRepositoryPort repository;
    private final TelegramBotPort bot;
    private final StaffPermissionCheckerPort permissions;
    private final Supplier<String> random;
    private final Clock clock;
    private final String publicOrigin;

    public TelegramSettingsService(TelegramSettingsRepositoryPort repository, TelegramBotPort bot,
            StaffPermissionCheckerPort permissions, Supplier<String> random, Clock clock, String publicOrigin) {
        this.repository = repository; this.bot = bot; this.permissions = permissions;
        this.random = random; this.clock = clock; this.publicOrigin = publicOrigin;
    }

    public TelegramSettingsView get(UUID user, UUID clinic) {
        require(user, clinic, StaffPermission.VIEW_CLINIC_SETTINGS, StaffPermission.MANAGE_INTEGRATIONS);
        return repository.findByClinicId(clinic).map(TelegramSettingsService::view).orElseGet(TelegramSettingsView::empty);
    }

    public TelegramSettingsView saveCredentials(UUID user, UUID clinic, String token) {
        requireManage(user, clinic);
        if (token == null || token.isBlank() || token.length() > 512 || token.contains(" "))
            throw new IllegalArgumentException("El token de Telegram no es válido.");
        final String username;
        try { username = bot.getBotUsername(token); }
        catch (RuntimeException rejected) { throw new IllegalArgumentException("Telegram rechazó las credenciales del bot."); }
        TelegramSettings updated = new TelegramSettings(clinic, token, username, random.get(), random.get(), null,
                null, null, LocalDateTime.now(clock));
        return view(repository.save(updated));
    }

    public TelegramSettingsView connect(UUID user, UUID clinic) {
        requireManage(user, clinic);
        TelegramSettings current = requireConfigured(clinic);
        String url = webhookUrl(current.webhookKey());
        bot.setWebhook(current.botToken(), url, current.webhookSecret());
        return view(repository.save(new TelegramSettings(clinic, current.botToken(), current.botUsername(),
                current.webhookKey(), current.webhookSecret(), LocalDateTime.now(clock), null,
                current.webhookVerifiedAt(), LocalDateTime.now(clock))));
    }

    public ConnectionTest testConnection(UUID user, UUID clinic) {
        requireManage(user, clinic);
        TelegramSettings current = requireConfigured(clinic);
        if (current.webhookRegisteredAt() == null || !bot.webhookIsActive(current.botToken(), webhookUrl(current.webhookKey())))
            throw new IllegalArgumentException("El webhook de Telegram no está activo. Conéctalo de nuevo.");
        LocalDateTime now = LocalDateTime.now(clock);
        repository.save(new TelegramSettings(clinic, current.botToken(), current.botUsername(), current.webhookKey(),
                current.webhookSecret(), current.webhookRegisteredAt(), now, now, now));
        return new ConnectionTest(true, "@" + current.botUsername() + " conectado y con webhook activo");
    }

    public TelegramSettingsView rotateWebhookKey(UUID user, UUID clinic) {
        requireManage(user, clinic);
        TelegramSettings current = requireConfigured(clinic);
        String key = random.get();
        String secret = random.get();
        bot.setWebhook(current.botToken(), webhookUrl(key), secret);
        return view(repository.save(new TelegramSettings(clinic, current.botToken(), current.botUsername(), key, secret,
                LocalDateTime.now(clock), null, null, LocalDateTime.now(clock))));
    }

    public void delete(UUID user, UUID clinic) {
        requireManage(user, clinic);
        // Si Telegram ya no reconoce el token (revocado), igual se debe poder borrar la configuración.
        repository.findByClinicId(clinic).ifPresent(current -> {
            try { bot.deleteWebhook(current.botToken()); } catch (RuntimeException ignored) { }
        });
        repository.delete(clinic);
    }

    public boolean isVerified(UUID clinic) {
        return repository.findByClinicId(clinic).map(s -> s.verifiedAt() != null && s.webhookRegisteredAt() != null).orElse(false);
    }

    private TelegramSettings requireConfigured(UUID clinic) {
        return repository.findByClinicId(clinic).orElseThrow(() -> new IllegalArgumentException("Primero configura las credenciales de Telegram."));
    }
    private String webhookUrl(String key) { return publicOrigin.replaceAll("/+$", "") + "/api/v1/public/telegram/webhook/" + key; }
    private void requireManage(UUID user, UUID clinic) { require(user, clinic, StaffPermission.MANAGE_INTEGRATIONS); }
    private void require(UUID user, UUID clinic, StaffPermission... accepted) {
        for (StaffPermission permission : accepted) if (permissions.hasPermission(clinic, user, permission)) return;
        throw new ClinicAccessDeniedException("No tienes permiso para administrar Telegram en esta clínica.");
    }
    private static TelegramSettingsView view(TelegramSettings s) {
        String hint = s.botToken().length() <= 4 ? "••••" : "••••" + s.botToken().substring(s.botToken().length() - 4);
        return new TelegramSettingsView(true, hint, s.botUsername(), "/api/v1/public/telegram/webhook/" + s.webhookKey(),
                s.webhookRegisteredAt() != null, s.verifiedAt(), s.webhookVerifiedAt());
    }
    public record TelegramSettingsView(boolean configured, String botTokenHint, String botUsername, String webhookPath,
            boolean webhookRegistered, LocalDateTime verifiedAt, LocalDateTime webhookVerifiedAt) {
        static TelegramSettingsView empty() { return new TelegramSettingsView(false, null, null, null, false, null, null); }
    }
    public record ConnectionTest(boolean ok, String detail) {}
}
