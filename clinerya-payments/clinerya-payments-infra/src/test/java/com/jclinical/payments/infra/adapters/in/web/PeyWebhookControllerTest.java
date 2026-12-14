package com.jclinical.payments.infra.adapters.in.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.payments.domain.webhook.InboxEntry;
import com.jclinical.payments.domain.webhook.InboxResult;
import com.jclinical.payments.domain.webhook.PeyWebhookService;
import com.jclinical.payments.domain.webhook.StandardWebhookSignature;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Recorre el controlador con el servicio real: firma, cuerpo crudo y códigos de respuesta. */
class PeyWebhookControllerTest {

    private static final byte[] KEY = "clave-de-prueba-del-webhook-pey!".getBytes(StandardCharsets.UTF_8);
    private static final String SECRET = "whsec_" + Base64.getEncoder().encodeToString(KEY);
    private static final long NOW = 1_765_300_000L;
    private static final String BODY =
            "{\"type\":\"payment.completed\",\"data\":{\"transactionId\":\"01JEXYZ\",\"chargeId\":\"chg_1\",\"amountCents\":15000}}";

    private final List<InboxEntry> stored = new ArrayList<>();
    private InboxResult next = InboxResult.NEW;

    private MockMvc mvc(Optional<StandardWebhookSignature> signature) {
        PeyWebhookService service = new PeyWebhookService(signature,
                new JacksonPeyWebhookPayloadReader(new ObjectMapper()),
                entry -> { stored.add(entry); return next; },
                Clock.fixed(Instant.ofEpochSecond(NOW), ZoneOffset.UTC));
        return MockMvcBuilders.standaloneSetup(new PeyWebhookController(service)).build();
    }

    private MockMvc mvc() {
        return mvc(Optional.of(new StandardWebhookSignature(SECRET, 300)));
    }

    private static String sign(String id, long timestamp, String body) throws Exception {
        return sign(id, timestamp, body.getBytes(StandardCharsets.UTF_8));
    }

    private static String sign(String id, long timestamp, byte[] body) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(KEY, "HmacSHA256"));
        mac.update((id + "." + timestamp + ".").getBytes(StandardCharsets.UTF_8));
        return "v1," + Base64.getEncoder().encodeToString(mac.doFinal(body));
    }

    @Test
    void aSignedNotificationIsStoredAndAnswered200() throws Exception {
        mvc().perform(post("/api/v1/public/payments/pey/webhook")
                        .contentType(MediaType.APPLICATION_JSON).content(BODY)
                        .header("webhook-id", "msg_1")
                        .header("webhook-timestamp", String.valueOf(NOW))
                        .header("webhook-signature", sign("msg_1", NOW, BODY)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"));

        assertEquals(1, stored.size());
        assertEquals(BODY, stored.get(0).rawBody());
        assertEquals("01JEXYZ", stored.get(0).transactionId());
        assertEquals(15000L, stored.get(0).paidAmountCents());
    }

    @Test
    void theSignatureIsCheckedOverTheExactBytesReceived() throws Exception {
        String reformatted = BODY.replace(",", ", ");

        mvc().perform(post("/api/v1/public/payments/pey/webhook")
                        .contentType(MediaType.APPLICATION_JSON).content(reformatted)
                        .header("webhook-id", "msg_1")
                        .header("webhook-timestamp", String.valueOf(NOW))
                        .header("webhook-signature", sign("msg_1", NOW, BODY)))
                .andExpect(status().isUnauthorized());

        assertTrue(stored.isEmpty());
    }

    @Test
    void aReplayIsStill200SoPeyStopsRetrying() throws Exception {
        next = InboxResult.REPLAY;

        mvc().perform(post("/api/v1/public/payments/pey/webhook")
                        .contentType(MediaType.APPLICATION_JSON).content(BODY)
                        .header("webhook-id", "msg_1")
                        .header("webhook-timestamp", String.valueOf(NOW))
                        .header("webhook-signature", sign("msg_1", NOW, BODY)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED_REPLAY"));
    }

    @Test
    void staleMissingAndUnconfiguredAreRejected() throws Exception {
        long old = NOW - 3600;
        mvc().perform(post("/api/v1/public/payments/pey/webhook")
                        .contentType(MediaType.APPLICATION_JSON).content(BODY)
                        .header("webhook-id", "msg_1")
                        .header("webhook-timestamp", String.valueOf(old))
                        .header("webhook-signature", sign("msg_1", old, BODY)))
                .andExpect(status().isUnauthorized());

        mvc().perform(post("/api/v1/public/payments/pey/webhook")
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isBadRequest());

        mvc(Optional.empty()).perform(post("/api/v1/public/payments/pey/webhook")
                        .contentType(MediaType.APPLICATION_JSON).content(BODY)
                        .header("webhook-id", "msg_1")
                        .header("webhook-timestamp", String.valueOf(NOW))
                        .header("webhook-signature", sign("msg_1", NOW, BODY)))
                .andExpect(status().isServiceUnavailable());

        assertTrue(stored.isEmpty());
    }

    @Test
    void anEmbeddedNulByteIsRejectedWithoutStoringTheWebhook() throws Exception {
        byte[] bodyWithNul = Arrays.copyOf(BODY.getBytes(StandardCharsets.UTF_8), BODY.length() + 1);

        mvc().perform(post("/api/v1/public/payments/pey/webhook")
                        .contentType(MediaType.APPLICATION_JSON).content(bodyWithNul)
                        .header("webhook-id", "msg_1")
                        .header("webhook-timestamp", String.valueOf(NOW))
                        .header("webhook-signature", sign("msg_1", NOW, bodyWithNul)))
                .andExpect(status().isBadRequest());

        assertTrue(stored.isEmpty());
    }

    @Test
    void aBodyLargerThan256KiBIsRejectedBeforeItIsStored() throws Exception {
        byte[] oversizedBody = " ".repeat(256 * 1024 + 1).getBytes(StandardCharsets.UTF_8);

        mvc().perform(post("/api/v1/public/payments/pey/webhook")
                        .contentType(MediaType.APPLICATION_JSON).content(oversizedBody)
                        .header("webhook-id", "msg_1")
                        .header("webhook-timestamp", String.valueOf(NOW))
                        .header("webhook-signature", sign("msg_1", NOW, oversizedBody)))
                .andExpect(status().isPayloadTooLarge());

        assertTrue(stored.isEmpty());
    }
}
