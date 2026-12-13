package com.jclinical.automation.domain.telegram;

import com.jclinical.core.security.StaffPermissionCheckerPort;
import com.jclinical.core.security.StaffPermission;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class TelegramSettingsServiceTest {
    private final UUID clinic = UUID.randomUUID();
    private final UUID user = UUID.randomUUID();
    private final Map<UUID, TelegramSettings> store = new HashMap<>();
    private final StringBuilder calls = new StringBuilder();
    private boolean allowed = true;
    private boolean deleteFails = false;
    private boolean webhookActive = true;
    private final AtomicInteger counter = new AtomicInteger();

    private final TelegramSettingsRepositoryPort repository = new TelegramSettingsRepositoryPort() {
        public Optional<TelegramSettings> findByClinicId(UUID id) { return Optional.ofNullable(store.get(id)); }
        public Optional<TelegramSettings> findByWebhookKey(String key) { return store.values().stream().filter(s -> s.webhookKey().equals(key)).findFirst(); }
        public TelegramSettings save(TelegramSettings s) { store.put(s.clinicId(), s); return s; }
        public void delete(UUID id) { store.remove(id); }
    };
    private final TelegramBotPort bot = new TelegramBotPort() {
        public String getBotUsername(String token) { if (token.startsWith("malo")) throw new IllegalStateException("401"); return "clinica_bot"; }
        public void setWebhook(String token, String url, String secret) { calls.append("set:").append(url).append(';'); }
        public void deleteWebhook(String token) { if (deleteFails) throw new IllegalStateException("401"); calls.append("delete;"); }
        public boolean webhookIsActive(String token, String url) { return webhookActive; }
    };
    private final StaffPermissionCheckerPort permissions = (c, u, p) -> allowed && p == StaffPermission.MANAGE_INTEGRATIONS;
    private final TelegramSettingsService service = new TelegramSettingsService(repository, bot, permissions,
            () -> "tok" + counter.incrementAndGet(), Clock.fixed(Instant.parse("2026-12-15T10:00:00Z"), ZoneOffset.UTC),
            "https://clinerya.example/");

    @Test
    void saveCredentialsChecksTheTokenAndGeneratesKeyAndSecretWithoutLeakingTheToken() {
        var view = service.saveCredentials(user, clinic, "123456:TEST-abcdef");
        assertEquals("clinica_bot", view.botUsername());
        assertEquals("••••cdef", view.botTokenHint());
        assertFalse(view.toString().contains("123456:TEST"));
        assertEquals("/api/v1/public/telegram/webhook/tok1", view.webhookPath());
        assertEquals("tok2", store.get(clinic).webhookSecret());
        assertFalse(service.isVerified(clinic));
    }

    @Test
    void anInvalidOrRejectedTokenIsNotSaved() {
        assertThrows(IllegalArgumentException.class, () -> service.saveCredentials(user, clinic, "con espacio"));
        assertThrows(IllegalArgumentException.class, () -> service.saveCredentials(user, clinic, "malo:token"));
        assertTrue(store.isEmpty());
    }

    @Test
    void everyOperationNeedsTheIntegrationsPermission() {
        allowed = false;
        assertThrows(RuntimeException.class, () -> service.saveCredentials(user, clinic, "123456:TEST-abcdef"));
        assertThrows(RuntimeException.class, () -> service.get(user, clinic));
        assertThrows(RuntimeException.class, () -> service.delete(user, clinic));
    }

    @Test
    void connectRegistersTheHttpsWebhookWithTheClinicSecretAndTestingVerifiesIt() {
        service.saveCredentials(user, clinic, "123456:TEST-abcdef");
        service.connect(user, clinic);
        assertEquals("set:https://clinerya.example/api/v1/public/telegram/webhook/tok1;", calls.toString());
        assertTrue(service.testConnection(user, clinic).ok());
        assertTrue(service.isVerified(clinic));
    }

    @Test
    void testConnectionFailsWhenTelegramDoesNotReportTheWebhook() {
        service.saveCredentials(user, clinic, "123456:TEST-abcdef");
        service.connect(user, clinic);
        webhookActive = false;
        assertThrows(IllegalArgumentException.class, () -> service.testConnection(user, clinic));
        assertFalse(service.isVerified(clinic));
    }

    @Test
    void rotatingTheKeyChangesUrlAndSecretAndRequiresVerifyingAgain() {
        service.saveCredentials(user, clinic, "123456:TEST-abcdef");
        service.connect(user, clinic);
        service.testConnection(user, clinic);
        service.rotateWebhookKey(user, clinic);
        assertNotEquals("tok1", store.get(clinic).webhookKey());
        assertNotEquals("tok2", store.get(clinic).webhookSecret());
        assertFalse(service.isVerified(clinic));
    }

    @Test
    void deleteStillRemovesTheSettingsWhenTelegramRejectsTheToken() {
        service.saveCredentials(user, clinic, "123456:TEST-abcdef");
        deleteFails = true;
        service.delete(user, clinic);
        assertTrue(store.isEmpty());
    }
}
