package com.jclinical.automation.domain.telegram;

public interface TelegramBotPort {
    String getBotUsername(String botToken);
    void setWebhook(String botToken, String webhookUrl, String secretToken);
    void deleteWebhook(String botToken);
    boolean webhookIsActive(String botToken, String expectedUrl);

    /** Fallo de Bot API saneado; nunca conserva URL, token ni cuerpo remoto. */
    class TelegramBotException extends RuntimeException {
        private final boolean rejected;

        public TelegramBotException(boolean rejected) {
            super("No se pudo completar la solicitud a Telegram.");
            this.rejected = rejected;
        }

        public boolean rejected() { return rejected; }
    }
}
