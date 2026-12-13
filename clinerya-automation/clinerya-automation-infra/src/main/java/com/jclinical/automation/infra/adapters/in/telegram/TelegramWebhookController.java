package com.jclinical.automation.infra.adapters.in.telegram;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.automation.domain.model.ChatMessage;
import com.jclinical.automation.domain.model.InboundMessage;
import com.jclinical.automation.domain.model.OutboundReply;
import com.jclinical.automation.domain.model.PatientNotification;
import com.jclinical.automation.domain.model.ChannelSettings;
import com.jclinical.automation.domain.ports.in.HandleInboundMessageUseCase;
import com.jclinical.automation.domain.ports.out.ChannelSettingsRepositoryPort;
import com.jclinical.automation.domain.ports.out.ChatHistoryPort;
import com.jclinical.automation.domain.ports.out.InboundMessageLedgerPort;
import com.jclinical.automation.domain.ports.out.OutboundMessageQueuePort;
import com.jclinical.automation.domain.telegram.TelegramLinksPort;
import com.jclinical.automation.domain.telegram.TelegramSettings;
import com.jclinical.automation.domain.telegram.TelegramSettingsRepositoryPort;
import com.jclinical.automation.infra.adapters.in.webhook.WebhookRateLimiter;
import com.jclinical.automation.infra.adapters.out.telegram.TelegramBotApi;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.security.MessageDigest;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;

/** Entrada pública del bot: valida clave y secreto antes de leer el contenido del update. */
@RestController
@RequestMapping("/api/v1/public/telegram/webhook/{webhookKey}")
public class TelegramWebhookController {
    private final TelegramSettingsRepositoryPort settings;
    private final ChannelSettingsRepositoryPort channels;
    private final TelegramLinksPort links;
    private final TelegramBotApi api;
    private final InboundMessageLedgerPort ledger;
    private final ChatHistoryPort history;
    private final HandleInboundMessageUseCase conversations;
    private final OutboundMessageQueuePort outbound;
    private final ObjectMapper json;
    private final WebhookRateLimiter rateLimiter;
    private final Clock clock;

    public TelegramWebhookController(TelegramSettingsRepositoryPort settings, ChannelSettingsRepositoryPort channels,
            TelegramLinksPort links, TelegramBotApi api, InboundMessageLedgerPort ledger, ChatHistoryPort history,
            HandleInboundMessageUseCase conversations, OutboundMessageQueuePort outbound, ObjectMapper json,
            WebhookRateLimiter rateLimiter, Clock clock) {
        this.settings=settings; this.channels=channels; this.links=links; this.api=api; this.ledger=ledger;
        this.history=history; this.conversations=conversations; this.outbound=outbound; this.json=json;
        this.rateLimiter=rateLimiter; this.clock=clock;
    }

    @PostMapping
    public ResponseEntity<Void> receive(@PathVariable String webhookKey, @RequestBody(required=false) byte[] body,
            @RequestHeader(name="X-Telegram-Bot-Api-Secret-Token", required=false) String secret) {
        if (!rateLimiter.tryAcquire(webhookKey)) return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).build();
        TelegramSettings bot = settings.findByWebhookKey(webhookKey).orElse(null);
        if (bot == null) return ResponseEntity.notFound().build();
        if (!same(bot.webhookSecret(), secret)) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        ChannelSettings clinic = channels.findByClinicId(bot.clinicId()).orElse(null);
        if (clinic == null || !clinic.enabled() || bot.verifiedAt() == null || bot.webhookRegisteredAt() == null)
            return ResponseEntity.ok().build();
        try { handle(bot, clinic.clinicId(), json.readTree(body == null ? new byte[0] : body)); }
        catch (Exception ignored) { /* Respuesta neutra: nunca propagar el contenido ni credenciales. */ }
        return ResponseEntity.ok().build();
    }

    private void handle(TelegramSettings bot, UUID clinic, JsonNode update) {
        long updateId = update.path("update_id").asLong(-1);
        JsonNode message = update.path("message");
        JsonNode callback = update.path("callback_query");
        boolean isCallback = callback.isObject();
        if (isCallback) message = callback.path("message");
        if (!message.isObject()) return;
        long chatId = message.path("chat").path("id").asLong(0);
        long fromId = (isCallback ? callback.path("from") : message.path("from")).path("id").asLong(-1);
        if (chatId == 0 || fromId < 0 || updateId < 0) return;
        // Solo chats privados: un grupo no identifica a una persona, así que nunca se vincula a un teléfono.
        if (!"private".equals(message.path("chat").path("type").asText())) return;
        LocalDateTime now = LocalDateTime.now(clock);
        String phone = links.phoneForChat(clinic, chatId).orElse(null);
        if (phone == null) {
            JsonNode contact = message.path("contact");
            if (contact.isObject()) {
                long ownerId = contact.path("user_id").asLong(-2);
                if (ownerId == fromId) {
                    String normalized = contact.path("phone_number").asText("").replaceAll("\\D", "");
                    if (normalized.length() >= 8 && normalized.length() <= 15) {
                        links.link(clinic, chatId, normalized); links.preferTelegram(clinic, normalized);
                        api.sendMessage(bot.botToken(), Map.of("chat_id", chatId,
                                "text", "Gracias. Ya puedes escribirnos por este chat."));
                    }
                    return;
                }
            }
            requestContact(bot, chatId); return;
        }
        if (!ledger.recordIfNew(clinic, "telegram:" + updateId, phone, now)) return;
        links.preferTelegram(clinic, phone);
        String text = isCallback ? callback.path("data").asText("") : message.path("text").asText("");
        String selected = isCallback ? links.optionForCallback(clinic, chatId, text).orElse(text) : null;
        if (isCallback) {
            try { api.answerCallbackQuery(bot.botToken(), Map.of("callback_query_id", callback.path("id").asText())); }
            catch (RuntimeException ignored) { }
        }
        history.record(new ChatMessage(UUID.randomUUID(), clinic, phone, ChatMessage.Direction.INBOUND,
                text.isBlank() ? "[Mensaje que no es texto]" : text, java.util.List.of(), now, null));
        for (OutboundReply reply : conversations.handle(new InboundMessage(clinic, phone, text, selected, now)))
            outbound.enqueue(new PatientNotification(clinic, phone, reply));
    }

    private void requestContact(TelegramSettings bot, long chatId) {
        Map<String,Object> keyboard = Map.of("keyboard", new Object[]{new Object[]{Map.of("text","Compartir mi teléfono",
                "request_contact",true)}}, "resize_keyboard", true, "one_time_keyboard", true);
        api.sendMessage(bot.botToken(), Map.of("chat_id", chatId,
                "text", "Para vincular tu teléfono, comparte tu contacto usando el botón.", "reply_markup", keyboard));
    }
    private static boolean same(String expected, String actual) {
        if (expected == null || actual == null) return false;
        return MessageDigest.isEqual(expected.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                actual.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
}
