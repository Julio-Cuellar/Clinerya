package com.jclinical.automation.domain.telegram;

public interface TelegramBotPort {
    String getBotUsername(String botToken);
    void setWebhook(String botToken, String webhookUrl, String secretToken);
    void deleteWebhook(String botToken);
    boolean webhookIsActive(String botToken, String expectedUrl);
}
