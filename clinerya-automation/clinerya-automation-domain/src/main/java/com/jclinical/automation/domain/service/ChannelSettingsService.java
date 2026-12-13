package com.jclinical.automation.domain.service;

import com.jclinical.automation.domain.model.AssistantPrompt;
import com.jclinical.automation.domain.model.ChannelSettings;
import com.jclinical.automation.domain.model.PromptMode;
import com.jclinical.automation.domain.agent.AgentCatalogPort;
import com.jclinical.automation.domain.agent.AgentCredentials;
import com.jclinical.automation.domain.agent.AgentCredentialsPort;
import com.jclinical.automation.domain.agent.AgentDescriptor;
import com.jclinical.automation.domain.agent.AgentProvider;
import com.jclinical.automation.domain.ports.out.TelegramReadinessPort;
import com.jclinical.automation.domain.ports.in.ManageChannelSettingsUseCase;
import com.jclinical.automation.domain.ports.out.ChannelConnectionCheckPort;
import com.jclinical.automation.domain.ports.out.ChannelConnectionCheckPort.CheckResult;
import com.jclinical.automation.domain.ports.out.ChannelSettingsAuditPort;
import com.jclinical.automation.domain.ports.out.ChannelSettingsRepositoryPort;
import com.jclinical.core.security.ClinicAccessDeniedException;
import com.jclinical.core.security.StaffPermission;
import com.jclinical.core.security.StaffPermissionCheckerPort;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Configuracion del asistente de cada clinica. Guarda los secretos tal cual (el adaptador los
 * cifra) pero nunca los devuelve; activar exige agente verificado y al menos un canal verificado.
 */
public class ChannelSettingsService implements ManageChannelSettingsUseCase {

    static final String WEBHOOK_PATH_PREFIX = "/api/v1/public/whatsapp/";
    static final int MIN_RETENTION_MONTHS = 1;
    static final int MAX_RETENTION_MONTHS = 60;

    private static final Pattern META_ID = Pattern.compile("\\d{5,30}");
    private static final Pattern NO_WHITESPACE = Pattern.compile("\\S+");
    private static final Pattern TEMPLATE_NAME = Pattern.compile("[a-z0-9_]{1,512}");
    private static final Pattern TEMPLATE_LANGUAGE = Pattern.compile("[a-z]{2,3}(_[A-Z]{2})?");
    private static final int MAX_TOKEN_LENGTH = 2048;
    private static final int MAX_SECRET_LENGTH = 512;

    private final ChannelSettingsRepositoryPort settings;
    private final ChannelSettingsAuditPort audit;
    private final ChannelConnectionCheckPort checks;
    private final AgentCatalogPort catalog;
    private final AgentCredentialsPort credentials;
    private final TelegramReadinessPort telegram;
    private final StaffPermissionCheckerPort permissions;
    private final Supplier<String> randomTokens;
    private final Clock clock;

    public ChannelSettingsService(ChannelSettingsRepositoryPort settings, ChannelSettingsAuditPort audit,
                                  ChannelConnectionCheckPort checks, StaffPermissionCheckerPort permissions,
                                  Supplier<String> randomTokens, Clock clock, AgentCatalogPort catalog,
                                  AgentCredentialsPort credentials, TelegramReadinessPort telegram) {
        this.settings = settings;
        this.audit = audit;
        this.checks = checks;
        this.catalog = catalog;
        this.credentials = credentials;
        this.telegram = telegram;
        this.permissions = permissions;
        this.randomTokens = randomTokens;
        this.clock = clock;
    }

    @Override
    public ChannelSettingsView getSettings(UUID actingUserId, UUID clinicId) {
        boolean manages = can(actingUserId, clinicId, StaffPermission.MANAGE_INTEGRATIONS);
        if (!manages && !can(actingUserId, clinicId, StaffPermission.VIEW_CLINIC_SETTINGS)) {
            throw new ClinicAccessDeniedException("No tienes permiso para ver la configuración de la clínica.");
        }
        return view(current(clinicId), manages);
    }

    @Override
    public ChannelSettingsView updateWhatsApp(UUID actingUserId, UUID clinicId, WhatsAppCredentials credentials) {
        requireManage(actingUserId, clinicId);
        String phoneNumberId = requireMetaId(credentials.phoneNumberId(), "El identificador del número de WhatsApp");
        String businessAccountId = requireMetaId(credentials.businessAccountId(), "El identificador de la cuenta de WhatsApp Business");
        settings.findByPhoneNumberId(phoneNumberId)
                .filter(other -> !other.clinicId().equals(clinicId))
                .ifPresent(other -> {
                    throw new IllegalArgumentException("Ese número de WhatsApp ya está conectado a otra clínica.");
                });

        ChannelSettings existing = current(clinicId);
        String accessToken = secretOrKeep(credentials.accessToken(), existing.whatsappAccessToken(),
                MAX_TOKEN_LENGTH, "El token de acceso");
        String appSecret = secretOrKeep(credentials.appSecret(), existing.whatsappAppSecret(),
                MAX_SECRET_LENGTH, "El secreto de la app de Meta");
        boolean changed = !Objects.equals(phoneNumberId, existing.whatsappPhoneNumberId())
                || !Objects.equals(businessAccountId, existing.whatsappBusinessAccountId())
                || !Objects.equals(accessToken, existing.whatsappAccessToken())
                || !Objects.equals(appSecret, existing.whatsappAppSecret());

        ChannelSettings.Builder updated = existing.toBuilder()
                .whatsappPhoneNumberId(phoneNumberId)
                .whatsappBusinessAccountId(businessAccountId)
                .whatsappAccessToken(accessToken)
                .whatsappAppSecret(appSecret);
        if (existing.webhookKey() == null) {
            updated.webhookKey(randomTokens.get());
        }
        if (existing.verifyToken() == null) {
            updated.verifyToken(randomTokens.get());
        }
        if (changed) {
            updated.whatsappVerifiedAt(null).enabled(false);
        }
        return save(updated, actingUserId, clinicId, "WHATSAPP_UPDATED");
    }

    @Override
    public ChannelSettingsView updateAgent(UUID actingUserId, UUID clinicId, AgentPreferences preferences) {
        requireManage(actingUserId, clinicId);
        AgentProvider provider = Objects.requireNonNull(preferences.provider(), "El agente de IA es obligatorio.");
        AgentDescriptor descriptor = catalog.find(provider)
                .orElseThrow(() -> new IllegalArgumentException("El agente de IA no es válido."));
        String model = isBlank(preferences.model()) ? descriptor.defaultModel() : preferences.model().trim();
        if (!catalog.accepts(provider, model)) {
            throw new IllegalArgumentException("El modelo no pertenece a la lista del agente seleccionado.");
        }
        AgentCredentials previous = credentials.find(clinicId, provider).orElse(null);
        String apiKey = secretOrKeep(preferences.apiKey(), previous == null ? null : previous.apiKey(),
                MAX_SECRET_LENGTH, "La clave del agente");
        if (apiKey == null) throw new IllegalArgumentException("La clave del agente es obligatoria.");
        LocalDateTime noticeAcceptedAt = credentials.noticeAcceptedAt(clinicId, provider);
        if (descriptor.requiresDataNotice() && noticeAcceptedAt == null) {
            if (!preferences.acceptDataNotice()) {
                throw new IllegalArgumentException("Debes aceptar el aviso sobre el tratamiento de datos para usar este agente.");
            }
            noticeAcceptedAt = now();
            audit.record(clinicId, actingUserId, "AGENT_NOTICE_ACCEPTED", noticeAcceptedAt);
        }
        boolean changed = previous == null || !Objects.equals(apiKey, previous.apiKey())
                || !Objects.equals(model, previous.model());
        credentials.save(new AgentCredentials(clinicId, provider, apiKey, model),
                changed ? null : credentials.verifiedAt(clinicId, provider), noticeAcceptedAt, actingUserId, now());
        ChannelSettings existing = current(clinicId);
        ChannelSettings.Builder updated = existing.toBuilder().activeAgent(provider);
        if (changed || existing.activeAgent() != provider) updated.enabled(false);
        return save(updated, actingUserId, clinicId, "AGENT_UPDATED");
    }

    @Override
    public ChannelSettingsView updateAssistant(UUID actingUserId, UUID clinicId, AssistantPreferences preferences) {
        requireManage(actingUserId, clinicId);
        int retention = preferences.chatRetentionMonths();
        if (retention < MIN_RETENTION_MONTHS || retention > MAX_RETENTION_MONTHS) {
            throw new IllegalArgumentException("El historial se conserva entre " + MIN_RETENTION_MONTHS + " y "
                    + MAX_RETENTION_MONTHS + " meses.");
        }
        PromptMode mode = preferences.promptMode() == null ? PromptMode.DEFAULT : preferences.promptMode();
        String customPrompt = null;
        if (mode == PromptMode.CUSTOM) {
            if (isBlank(preferences.customPrompt())) {
                throw new IllegalArgumentException("Escribe el prompt personalizado o usa el predeterminado.");
            }
            customPrompt = preferences.customPrompt().trim();
            if (customPrompt.length() > AssistantPrompt.MAX_LENGTH) {
                throw new IllegalArgumentException("El prompt no puede pasar de " + AssistantPrompt.MAX_LENGTH + " caracteres.");
            }
        }
        ChannelSettings.Builder updated = current(clinicId).toBuilder()
                .promptMode(mode)
                .customPrompt(customPrompt)
                .chatRetentionMonths(retention);
        return save(updated, actingUserId, clinicId, "ASSISTANT_UPDATED");
    }

    @Override
    public ChannelSettingsView removeSecret(UUID actingUserId, UUID clinicId, SecretKind kind) {
        requireManage(actingUserId, clinicId);
        ChannelSettings.Builder updated = current(clinicId).toBuilder().enabled(false);
        switch (kind) {
            case WHATSAPP_ACCESS_TOKEN -> updated.whatsappAccessToken(null).whatsappVerifiedAt(null);
            case WHATSAPP_APP_SECRET -> updated.whatsappAppSecret(null);
            case GEMINI_API_KEY, DEEPSEEK_API_KEY, OPENROUTER_API_KEY -> {
                AgentProvider provider = switch (kind) {
                    case GEMINI_API_KEY -> AgentProvider.GEMINI;
                    case DEEPSEEK_API_KEY -> AgentProvider.DEEPSEEK;
                    case OPENROUTER_API_KEY -> AgentProvider.OPENROUTER;
                    default -> throw new IllegalStateException("Tipo de secreto no compatible.");
                };
                credentials.delete(clinicId, provider);
                if (current(clinicId).activeAgent() == provider) updated.enabled(false);
            }
        }
        return save(updated, actingUserId, clinicId, "SECRET_REMOVED:" + kind.name());
    }

    @Override
    public ChannelSettingsView updateTemplates(UUID actingUserId, UUID clinicId, TemplateSettings templates) {
        requireManage(actingUserId, clinicId);
        String language = isBlank(templates.languageCode())
                ? ChannelSettings.DEFAULT_TEMPLATE_LANGUAGE : templates.languageCode().trim();
        if (!TEMPLATE_LANGUAGE.matcher(language).matches()) {
            throw new IllegalArgumentException("El idioma de la plantilla debe tener el formato de Meta, por ejemplo es_MX.");
        }
        ChannelSettings.Builder updated = current(clinicId).toBuilder()
                .patientTemplateName(templateName(templates.patientTemplateName()))
                .doctorTemplateName(templateName(templates.doctorTemplateName()))
                .templateLanguage(language);
        return save(updated, actingUserId, clinicId, "TEMPLATES_UPDATED");
    }

    private static String templateName(String value) {
        if (isBlank(value)) {
            return null;
        }
        String trimmed = value.trim();
        if (!TEMPLATE_NAME.matcher(trimmed).matches()) {
            throw new IllegalArgumentException("El nombre de la plantilla debe ser el de Meta: minúsculas, números y guion bajo.");
        }
        return trimmed;
    }

    @Override
    public ChannelSettingsView regenerateVerifyToken(UUID actingUserId, UUID clinicId) {
        requireManage(actingUserId, clinicId);
        return save(current(clinicId).toBuilder().verifyToken(randomTokens.get()), actingUserId, clinicId,
                "VERIFY_TOKEN_REGENERATED");
    }

    @Override
    public ConnectionTestResult testConnection(UUID actingUserId, UUID clinicId) {
        requireManage(actingUserId, clinicId);
        ChannelSettings existing = current(clinicId);
        LocalDateTime now = now();

        boolean whatsappTested = existing.whatsappPhoneNumberId() != null && existing.whatsappAccessToken() != null;
        CheckResult whatsapp = whatsappTested
                ? checks.checkWhatsApp(existing.whatsappPhoneNumberId(), existing.whatsappAccessToken())
                : new CheckResult(false, "WhatsApp no tiene credenciales configuradas.");
        if (existing.activeAgent() == null) throw new IllegalArgumentException("Selecciona un agente de IA antes de probar la conexión.");
        AgentCredentials active = credentials.find(clinicId, existing.activeAgent())
                .orElseThrow(() -> new IllegalArgumentException("Configura la clave del agente seleccionado antes de probar la conexión."));
        CheckResult agent = checks.checkAgent(active.provider(), active.apiKey(), active.model());
        credentials.save(active, agent.ok() ? now : null,
                credentials.noticeAcceptedAt(clinicId, active.provider()), actingUserId, now);
        save(existing.toBuilder().whatsappVerifiedAt(whatsappTested && whatsapp.ok() ? now : null),
                actingUserId, clinicId, "CONNECTION_TESTED");
        return new ConnectionTestResult(whatsappTested, whatsappTested && whatsapp.ok(), whatsapp.detail(),
                active.provider(), agent.ok(), agent.detail());
    }

    @Override
    public ChannelSettingsView setEnabled(UUID actingUserId, UUID clinicId, boolean enabled) {
        requireManage(actingUserId, clinicId);
        ChannelSettings existing = current(clinicId);
        if (enabled) {
            List<String> missing = missingToEnable(existing);
            if (!missing.isEmpty()) {
                throw new IllegalStateException("Para activar el asistente falta: " + String.join(", ", missing) + ".");
            }
        }
        return save(existing.toBuilder().enabled(enabled), actingUserId, clinicId, enabled ? "ENABLED" : "DISABLED");
    }

    // ---- utilidades -------------------------------------------------------------------------

    private ChannelSettingsView save(ChannelSettings.Builder updated, UUID actingUserId, UUID clinicId, String action) {
        LocalDateTime now = now();
        ChannelSettings saved = settings.save(updated.updatedBy(actingUserId).updatedAt(now).build());
        audit.record(clinicId, actingUserId, action, now);
        return view(saved, true);
    }

    private ChannelSettings current(UUID clinicId) {
        return settings.findByClinicId(clinicId).orElseGet(() -> ChannelSettings.unconfigured(clinicId));
    }

    private ChannelSettingsView view(ChannelSettings current, boolean includeVerifyToken) {
        List<AgentView> agentViews = catalog.agents().stream().map(descriptor -> {
            AgentCredentials stored = credentials.find(current.clinicId(), descriptor.provider()).orElse(null);
            String model = stored == null ? null : stored.model();
            return new AgentView(descriptor.provider(), descriptor.provider().displayName(), descriptor.defaultModel(),
                    descriptor.models(), stored != null, stored == null ? null : hint(stored.apiKey()), model,
                    model == null || descriptor.accepts(model), credentials.verifiedAt(current.clinicId(), descriptor.provider()),
                    descriptor.requiresDataNotice(), credentials.noticeAcceptedAt(current.clinicId(), descriptor.provider()));
        }).toList();
        return new ChannelSettingsView(
                current.whatsappPhoneNumberId(),
                current.whatsappBusinessAccountId(),
                hint(current.whatsappAccessToken()),
                hint(current.whatsappAppSecret()),
                current.activeAgent(),
                agentViews,
                current.promptMode(),
                current.customPrompt(),
                AssistantPrompt.DEFAULT,
                current.webhookKey() == null ? null : WEBHOOK_PATH_PREFIX + current.webhookKey(),
                includeVerifyToken ? current.verifyToken() : null,
                current.chatRetentionMonths(),
                current.enabled(),
                current.whatsappVerifiedAt(),
                missingToEnable(current),
                current.patientTemplateName(),
                current.doctorTemplateName(),
                current.templateLanguage());
    }

    private List<String> missingToEnable(ChannelSettings current) {
        List<String> missing = new ArrayList<>();
        if (current.activeAgent() == null) missing.add("elegir un agente de IA");
        else if (credentials.find(current.clinicId(), current.activeAgent()).isEmpty()) missing.add("configurar la clave de " + current.activeAgent().displayName());
        else if (credentials.verifiedAt(current.clinicId(), current.activeAgent()) == null) missing.add("probar la conexión de " + current.activeAgent().displayName());
        boolean whatsappReady = current.whatsappPhoneNumberId() != null && current.whatsappAccessToken() != null
                && current.whatsappAppSecret() != null && current.whatsappVerifiedAt() != null;
        boolean telegramReady = telegram.isVerified(current.clinicId());
        if (!whatsappReady && !telegramReady) missing.add("conectar WhatsApp o Telegram");
        return List.copyOf(missing);
    }

    private static String hint(String secret) {
        if (secret == null) {
            return null;
        }
        return "••••" + (secret.length() > 4 ? secret.substring(secret.length() - 4) : "");
    }

    private static String requireMetaId(String value, String label) {
        String trimmed = value == null ? "" : value.trim();
        if (!META_ID.matcher(trimmed).matches()) {
            throw new IllegalArgumentException(label + " debe ser el número que muestra Meta (solo dígitos).");
        }
        return trimmed;
    }

    private static String secretOrKeep(String provided, String existing, int maxLength, String label) {
        if (isBlank(provided)) {
            return existing;
        }
        String trimmed = provided.trim();
        if (!NO_WHITESPACE.matcher(trimmed).matches() || trimmed.length() > maxLength) {
            throw new IllegalArgumentException(label + " no es válido: revisa que lo copiaste completo y sin espacios.");
        }
        return trimmed;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private void requireManage(UUID actingUserId, UUID clinicId) {
        if (!can(actingUserId, clinicId, StaffPermission.MANAGE_INTEGRATIONS)) {
            throw new ClinicAccessDeniedException("Solo quien administra las integraciones puede configurar el asistente.");
        }
    }

    private boolean can(UUID actingUserId, UUID clinicId, StaffPermission permission) {
        return actingUserId != null && permissions.hasPermission(clinicId, actingUserId, permission);
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock);
    }
}
