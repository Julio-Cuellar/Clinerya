package com.jclinical.automation.domain.telegram;

import java.time.LocalDateTime;
import java.util.UUID;

/** Credenciales y estado de Telegram; los secretos solo se consumen dentro de adaptadores. */
public record TelegramSettings(UUID clinicId, String botToken, String botUsername, String webhookKey,
                               String webhookSecret, LocalDateTime webhookRegisteredAt,
                               LocalDateTime verifiedAt, LocalDateTime webhookVerifiedAt,
                               LocalDateTime updatedAt) {
    @Override public String toString() { return "TelegramSettings[redacted]"; }
}
