package com.jclinical.automation.domain.telegram;

import java.util.Optional;
import java.util.UUID;

/** Vínculos chat-teléfono y canal saliente preferido por contacto. */
public interface TelegramLinksPort {
    Optional<String> phoneForChat(UUID clinicId, long chatId);
    void link(UUID clinicId, long chatId, String phone);
    void preferTelegram(UUID clinicId, String phone);
    void preferWhatsApp(UUID clinicId, String phone);
    Optional<String> preferredChannel(UUID clinicId, String phone);
    Optional<Long> chatForPhone(UUID clinicId, String phone);
    void storeCallbackOption(UUID clinicId, long chatId, String callbackData, String optionId);
    Optional<String> optionForCallback(UUID clinicId, long chatId, String callbackData);
}
