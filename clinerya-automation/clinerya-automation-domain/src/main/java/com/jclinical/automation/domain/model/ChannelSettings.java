package com.jclinical.automation.domain.model;

import com.jclinical.automation.domain.agent.AgentProvider;

import java.time.LocalDateTime;
import java.util.UUID;

/** Configuración del asistente y WhatsApp de una clínica. Los secretos no se devuelven a la pantalla. */
public record ChannelSettings(
        UUID clinicId, String whatsappPhoneNumberId, String whatsappBusinessAccountId,
        String whatsappAccessToken, String whatsappAppSecret, String verifyToken, String webhookKey,
        AgentProvider activeAgent, PromptMode promptMode, String customPrompt, int chatRetentionMonths,
        boolean enabled, LocalDateTime whatsappVerifiedAt, UUID updatedBy, LocalDateTime updatedAt,
        String patientTemplateName, String doctorTemplateName, String templateLanguage) {

    public static final int DEFAULT_CHAT_RETENTION_MONTHS = 12;
    public static final String DEFAULT_TEMPLATE_LANGUAGE = "es_MX";

    public static ChannelSettings unconfigured(UUID clinicId) {
        return new ChannelSettings(clinicId, null, null, null, null, null, null, null,
                PromptMode.DEFAULT, null, DEFAULT_CHAT_RETENTION_MONTHS, false, null, null, null,
                null, null, DEFAULT_TEMPLATE_LANGUAGE);
    }

    public Builder toBuilder() { return new Builder(this); }

    public static final class Builder {
        private UUID clinicId;
        private String whatsappPhoneNumberId, whatsappBusinessAccountId, whatsappAccessToken, whatsappAppSecret;
        private String verifyToken, webhookKey;
        private AgentProvider activeAgent;
        private PromptMode promptMode;
        private String customPrompt;
        private int chatRetentionMonths;
        private boolean enabled;
        private LocalDateTime whatsappVerifiedAt, updatedAt;
        private UUID updatedBy;
        private String patientTemplateName, doctorTemplateName, templateLanguage;

        private Builder(ChannelSettings source) {
            clinicId=source.clinicId; whatsappPhoneNumberId=source.whatsappPhoneNumberId;
            whatsappBusinessAccountId=source.whatsappBusinessAccountId; whatsappAccessToken=source.whatsappAccessToken;
            whatsappAppSecret=source.whatsappAppSecret; verifyToken=source.verifyToken; webhookKey=source.webhookKey;
            activeAgent=source.activeAgent; promptMode=source.promptMode; customPrompt=source.customPrompt;
            chatRetentionMonths=source.chatRetentionMonths; enabled=source.enabled; whatsappVerifiedAt=source.whatsappVerifiedAt;
            updatedBy=source.updatedBy; updatedAt=source.updatedAt; patientTemplateName=source.patientTemplateName;
            doctorTemplateName=source.doctorTemplateName; templateLanguage=source.templateLanguage;
        }

        public Builder whatsappPhoneNumberId(String v){whatsappPhoneNumberId=v;return this;}
        public Builder whatsappBusinessAccountId(String v){whatsappBusinessAccountId=v;return this;}
        public Builder whatsappAccessToken(String v){whatsappAccessToken=v;return this;}
        public Builder whatsappAppSecret(String v){whatsappAppSecret=v;return this;}
        public Builder verifyToken(String v){verifyToken=v;return this;}
        public Builder webhookKey(String v){webhookKey=v;return this;}
        public Builder activeAgent(AgentProvider v){activeAgent=v;return this;}
        public Builder promptMode(PromptMode v){promptMode=v;return this;}
        public Builder customPrompt(String v){customPrompt=v;return this;}
        public Builder chatRetentionMonths(int v){chatRetentionMonths=v;return this;}
        public Builder enabled(boolean v){enabled=v;return this;}
        public Builder whatsappVerifiedAt(LocalDateTime v){whatsappVerifiedAt=v;return this;}
        public Builder updatedBy(UUID v){updatedBy=v;return this;}
        public Builder updatedAt(LocalDateTime v){updatedAt=v;return this;}
        public Builder patientTemplateName(String v){patientTemplateName=v;return this;}
        public Builder doctorTemplateName(String v){doctorTemplateName=v;return this;}
        public Builder templateLanguage(String v){templateLanguage=v;return this;}

        public ChannelSettings build() {
            return new ChannelSettings(clinicId,whatsappPhoneNumberId,whatsappBusinessAccountId,whatsappAccessToken,
                    whatsappAppSecret,verifyToken,webhookKey,activeAgent,promptMode,customPrompt,chatRetentionMonths,
                    enabled,whatsappVerifiedAt,updatedBy,updatedAt,patientTemplateName,doctorTemplateName,templateLanguage);
        }
    }
}
