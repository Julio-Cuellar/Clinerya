package com.jclinical.automation.infra.adapters.out.telegram;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jclinical.automation.domain.model.ConversationOption;
import com.jclinical.automation.domain.model.OutboundReply;
import com.jclinical.automation.domain.ports.out.WhatsAppSenderPort.SendResult;
import com.jclinical.automation.domain.telegram.TelegramLinksPort;
import com.jclinical.automation.domain.telegram.TelegramOutboundPort;
import com.jclinical.automation.domain.telegram.TelegramSettings;
import com.jclinical.automation.domain.telegram.TelegramSettingsRepositoryPort;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** Envía mensajes al bot y convierte opciones de conversación en teclado en línea. */
public class TelegramOutboundSender implements TelegramOutboundPort {
    private final TelegramSettingsRepositoryPort settings;
    private final TelegramLinksPort links;
    private final TelegramBotApi api;
    private final com.fasterxml.jackson.databind.ObjectMapper json;
    public TelegramOutboundSender(TelegramSettingsRepositoryPort settings, TelegramLinksPort links,
                                  TelegramBotApi api, com.fasterxml.jackson.databind.ObjectMapper json) {
        this.settings = settings; this.links = links; this.api = api; this.json = json;
    }
    @Override public String channel() { return "TELEGRAM"; }
    @Override public SendResult send(UUID clinic, String phone, OutboundReply reply) {
        try {
            TelegramSettings bot = settings.findByClinicId(clinic).filter(s -> s.verifiedAt() != null && s.webhookRegisteredAt() != null)
                    .orElse(null);
            Long chat = links.chatForPhone(clinic, phone).orElse(null);
            if (bot == null || chat == null) return SendResult.failed(false, "El contacto no tiene Telegram configurado.");
            if (reply.hasImage()) {
                try { api.sendPhoto(bot.botToken(), chat, reply.imagePng(), reply.imageCaption());
                    return SendResult.ok("telegram-photo");
                } catch (RuntimeException photoFailure) { /* texto de respaldo en el mismo intento */ }
            }
            ObjectNode body = json.createObjectNode().put("chat_id", chat).put("text", reply.text());
            if (!reply.options().isEmpty()) body.set("reply_markup", inlineKeyboard(clinic, chat, reply));
            api.sendMessage(bot.botToken(), json.convertValue(body, java.util.Map.class));
            return SendResult.ok("telegram-message");
        } catch (RuntimeException safeFailure) {
            return SendResult.failed(true, "No se pudo enviar el mensaje por Telegram.");
        }
    }
    private ObjectNode inlineKeyboard(UUID clinic, long chat, OutboundReply reply) {
        ObjectNode markup = json.createObjectNode(); ArrayNode rows = markup.putArray("inline_keyboard");
        for (ConversationOption option : reply.options()) {
            ObjectNode row = rows.addArray().addObject();
            row.put("text", option.label());
            String callback = option.id();
            if (callback.getBytes(StandardCharsets.UTF_8).length > 64) {
                callback = "o" + UUID.randomUUID().toString().replace("-", "");
                links.storeCallbackOption(clinic, chat, callback, option.id());
            }
            row.put("callback_data", callback);
        }
        return markup;
    }
}
