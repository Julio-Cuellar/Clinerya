package com.jclinical.automation.infra.adapters.in.telegram;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.automation.domain.model.ChannelSettings;
import com.jclinical.automation.domain.model.InboundMessage;
import com.jclinical.automation.domain.model.OutboundReply;
import com.jclinical.automation.domain.model.PatientNotification;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TelegramWebhookControllerTest {
    private static final String KEY = "clave-publica";
    private static final String SECRET = "secreto-de-telegram";
    private final UUID clinic = UUID.randomUUID();
    private final LocalDateTime t0 = LocalDateTime.of(2026, 12, 15, 10, 0);
    private TelegramSettingsRepositoryPort settings;
    private ChannelSettingsRepositoryPort channels;
    private TelegramLinksPort links;
    private TelegramBotApi api;
    private InboundMessageLedgerPort ledger;
    private ChatHistoryPort history;
    private HandleInboundMessageUseCase conversations;
    private OutboundMessageQueuePort outbound;
    private TelegramWebhookController controller;

    @BeforeEach
    void setUp() {
        settings = mock(TelegramSettingsRepositoryPort.class);
        channels = mock(ChannelSettingsRepositoryPort.class);
        links = mock(TelegramLinksPort.class);
        api = mock(TelegramBotApi.class);
        ledger = mock(InboundMessageLedgerPort.class);
        history = mock(ChatHistoryPort.class);
        conversations = mock(HandleInboundMessageUseCase.class);
        outbound = mock(OutboundMessageQueuePort.class);
        when(settings.findByWebhookKey(KEY)).thenReturn(Optional.of(bot(t0, t0)));
        when(channels.findByClinicId(clinic)).thenReturn(Optional.of(
                ChannelSettings.unconfigured(clinic).toBuilder().enabled(true).build()));
        when(ledger.recordIfNew(any(), anyString(), anyString(), any())).thenReturn(true);
        controller = new TelegramWebhookController(settings, channels, links, api, ledger, history, conversations,
                outbound, new ObjectMapper(), new WebhookRateLimiter(1000, System::currentTimeMillis),
                Clock.fixed(Instant.parse("2026-12-15T10:00:00Z"), ZoneOffset.UTC));
    }

    private TelegramSettings bot(LocalDateTime registered, LocalDateTime verified) {
        return new TelegramSettings(clinic, "123456:TEST-token", "clinica_bot", KEY, SECRET, registered, verified, verified, t0);
    }

    private HttpStatus post(String key, String secret, String json) {
        return HttpStatus.valueOf(controller.receive(key, json.getBytes(StandardCharsets.UTF_8), secret).getStatusCode().value());
    }

    private static String text(long updateId, long chatId, String type, long fromId, String text) {
        return "{\"update_id\":" + updateId + ",\"message\":{\"chat\":{\"id\":" + chatId + ",\"type\":\"" + type
                + "\"},\"from\":{\"id\":" + fromId + "},\"text\":\"" + text + "\"}}";
    }

    private static String contact(long chatId, String type, long fromId, long contactOwner, String phone) {
        return "{\"update_id\":9,\"message\":{\"chat\":{\"id\":" + chatId + ",\"type\":\"" + type + "\"},\"from\":{\"id\":" + fromId
                + "},\"contact\":{\"user_id\":" + contactOwner + ",\"phone_number\":\"" + phone + "\"}}}";
    }

    @Test
    void unknownKeyIs404WithoutTouchingAnything() {
        assertEquals(HttpStatus.NOT_FOUND, post("otra", SECRET, "{}"));
        verifyNoInteractions(conversations, outbound, links);
    }

    @Test
    void missingOrWrongSecretIs401AndTheBodyIsNotProcessed() {
        assertEquals(HttpStatus.UNAUTHORIZED, post(KEY, null, text(1, 7, "private", 7, "hola")));
        assertEquals(HttpStatus.UNAUTHORIZED, post(KEY, "otro-secreto", text(1, 7, "private", 7, "hola")));
        verifyNoInteractions(conversations, outbound, links, ledger);
    }

    @Test
    void anUnverifiedOrDisabledBotAnswers200AndIgnoresTheUpdate() {
        when(settings.findByWebhookKey(KEY)).thenReturn(Optional.of(bot(t0, null)));
        assertEquals(HttpStatus.OK, post(KEY, SECRET, text(1, 7, "private", 7, "hola")));
        when(settings.findByWebhookKey(KEY)).thenReturn(Optional.of(bot(t0, t0)));
        when(channels.findByClinicId(clinic)).thenReturn(Optional.of(ChannelSettings.unconfigured(clinic)));
        assertEquals(HttpStatus.OK, post(KEY, SECRET, text(2, 7, "private", 7, "hola")));
        verifyNoInteractions(conversations, outbound);
    }

    @Test
    void aLinkedChatFeedsTheNormalFlowAndEnqueuesTheReplies() {
        when(links.phoneForChat(clinic, 7L)).thenReturn(Optional.of("5215512345678"));
        when(conversations.handle(any())).thenReturn(List.of(OutboundReply.text("¡Hola!")));
        assertEquals(HttpStatus.OK, post(KEY, SECRET, text(5, 7, "private", 7, "quiero una cita")));
        verify(ledger).recordIfNew(eq(clinic), eq("telegram:5"), eq("5215512345678"), any());
        verify(conversations).handle(new InboundMessage(clinic, "5215512345678", "quiero una cita", null, t0));
        verify(outbound).enqueue(any(PatientNotification.class));
        verify(links).preferTelegram(clinic, "5215512345678");
    }

    @Test
    void aRepeatedUpdateIdIsProcessedOnlyOnce() {
        when(links.phoneForChat(clinic, 7L)).thenReturn(Optional.of("5215512345678"));
        when(ledger.recordIfNew(any(), anyString(), anyString(), any())).thenReturn(false);
        assertEquals(HttpStatus.OK, post(KEY, SECRET, text(5, 7, "private", 7, "hola")));
        verifyNoInteractions(conversations, outbound);
    }

    @Test
    void anUnknownChatIsAskedForItsContactAndNothingElseHappens() {
        assertEquals(HttpStatus.OK, post(KEY, SECRET, text(5, 7, "private", 7, "hola")));
        verify(api).sendMessage(eq("123456:TEST-token"), any());
        verify(links, never()).link(any(), anyLong(), anyString());
        verifyNoInteractions(conversations, outbound);
    }

    @Test
    void sharingYourOwnContactLinksThePhone() {
        assertEquals(HttpStatus.OK, post(KEY, SECRET, contact(7, "private", 7, 7, "+52 55 1234 5678")));
        verify(links).link(clinic, 7L, "525512345678");
        verify(links).preferTelegram(clinic, "525512345678");
    }

    @Test
    void sharingSomeoneElsesContactNeverLinks() {
        assertEquals(HttpStatus.OK, post(KEY, SECRET, contact(7, "private", 7, 8, "+52 55 1234 5678")));
        verify(links, never()).link(any(), anyLong(), anyString());
    }

    @Test
    void groupChatsCanNeverBeLinkedToAPhone() {
        assertEquals(HttpStatus.OK, post(KEY, SECRET, contact(-100, "group", 7, 7, "+52 55 1234 5678")));
        verify(links, never()).link(any(), anyLong(), anyString());
    }

    @Test
    void malformedJsonStillAnswers200() {
        assertEquals(HttpStatus.OK, post(KEY, SECRET, "{no es json"));
    }
}
