package com.jclinical.automation.infra.adapters.out.telegram;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.automation.domain.model.OutboundReply;
import com.jclinical.automation.domain.ports.out.WhatsAppSenderPort.SendResult;
import com.jclinical.automation.domain.telegram.TelegramLinksPort;
import com.jclinical.automation.domain.telegram.TelegramSettings;
import com.jclinical.automation.domain.telegram.TelegramSettingsRepositoryPort;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TelegramOutboundSenderTest {
    private final UUID clinic = UUID.randomUUID();
    private final ObjectMapper json = new ObjectMapper();

    private TelegramOutboundSender sender(TelegramBotApi api) {
        TelegramSettingsRepositoryPort settings = mock(TelegramSettingsRepositoryPort.class);
        LocalDateTime now = LocalDateTime.of(2026, 12, 15, 10, 0);
        when(settings.findByClinicId(clinic)).thenReturn(Optional.of(new TelegramSettings(clinic, "123456:TEST-token",
                "bot", "k", "s", now, now, now, now)));
        TelegramLinksPort links = mock(TelegramLinksPort.class);
        when(links.chatForPhone(clinic, "5215512345678")).thenReturn(Optional.of(77L));
        return new TelegramOutboundSender(settings, links, api, json);
    }

    @Test
    void everySentMessageGetsItsOwnProviderIdBecauseTheQueueRequiresUniqueIds() throws Exception {
        TelegramBotApi api = mock(TelegramBotApi.class);
        when(api.sendMessage(anyString(), any()))
                .thenReturn(json.readTree("{\"message_id\":501}"), json.readTree("{\"message_id\":502}"));
        TelegramOutboundSender sender = sender(api);
        SendResult first = sender.send(clinic, "5215512345678", OutboundReply.text("uno"));
        SendResult second = sender.send(clinic, "5215512345678", OutboundReply.text("dos"));
        assertTrue(first.sent() && second.sent());
        assertNotEquals(first.waMessageId(), second.waMessageId());
        assertEquals("telegram:77:501", first.waMessageId());
    }

    @Test
    void aMissingProviderMessageIdStillProducesAUniqueId() throws Exception {
        TelegramBotApi api = mock(TelegramBotApi.class);
        when(api.sendMessage(anyString(), any())).thenReturn(json.readTree("{}"));
        TelegramOutboundSender sender = sender(api);
        assertNotEquals(sender.send(clinic, "5215512345678", OutboundReply.text("uno")).waMessageId(),
                sender.send(clinic, "5215512345678", OutboundReply.text("dos")).waMessageId());
    }

    @Test
    void aFailingApiIsRetryableAndNeverLeaksDetails() {
        TelegramBotApi api = mock(TelegramBotApi.class);
        when(api.sendMessage(anyString(), any())).thenThrow(new IllegalStateException("boom 123456:TEST-token"));
        SendResult result = sender(api).send(clinic, "5215512345678", OutboundReply.text("uno"));
        assertFalse(result.sent());
        assertTrue(result.retryable());
        assertFalse(result.error().contains("TEST-token"));
    }
}
