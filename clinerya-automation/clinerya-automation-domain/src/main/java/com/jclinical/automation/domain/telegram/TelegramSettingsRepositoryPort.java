package com.jclinical.automation.domain.telegram;

import java.util.Optional;
import java.util.UUID;

public interface TelegramSettingsRepositoryPort {
    Optional<TelegramSettings> findByClinicId(UUID clinicId);
    Optional<TelegramSettings> findByWebhookKey(String webhookKey);
    TelegramSettings save(TelegramSettings settings);
    void delete(UUID clinicId);
}
