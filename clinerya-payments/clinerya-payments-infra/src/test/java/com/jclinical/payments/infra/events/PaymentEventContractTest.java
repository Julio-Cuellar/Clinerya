package com.jclinical.payments.infra.events;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.core.events.PaymentCodiConfirmedEvent;
import com.jclinical.payments.domain.events.DeterministicIds;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort;
import com.jclinical.payments.domain.review.ConfirmedPayment;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.core.ParameterizedTypeReference;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Contrato de los eventos de B8/B9 tal como salen al broker: se serializan con el MISMO convertidor que usa
 * {@code RabbitTemplate} (el del relay del outbox) y se comparan con (a) el esquema congelado del antifraude y
 * (b) el record que consume A5/B10, sin importar el módulo de Automation.
 */
class PaymentEventContractTest {

    private static final UUID INTENT = UUID.fromString("7f3c9d10-2222-4444-8888-1234567890cd");
    private static final UUID CLINIC = UUID.fromString("2c8e1a40-1111-4444-8888-1234567890ab");
    private static final UUID REQUEST = UUID.fromString("30000000-0000-0000-0000-000000000001");
    private static final Instant NOW = Instant.parse("2026-12-14T15:35:10Z");
    private static final Instant PAID_AT = Instant.parse("2026-12-14T15:29:05Z");

    private final ObjectMapper json = new ObjectMapper();
    private final Jackson2JsonMessageConverter converter = new Jackson2JsonMessageConverter();

    private static Path contracts() {
        return Path.of("../../docs/contracts/antifraud").normalize();
    }

    private JsonNode wire(Object payload) throws Exception {
        Message message = converter.toMessage(payload, new MessageProperties());
        return json.readTree(new String(message.getBody(), StandardCharsets.UTF_8));
    }

    @Test
    void confirmedOnTheWireHasExactlyTheFieldsOfTheFrozenContractWithoutPersonalData() throws Exception {
        List<Object> published = new ArrayList<>();
        new OutboxPaymentEvents((key, payload) -> published.add(payload), Clock.fixed(NOW, ZoneOffset.UTC))
                .enqueueConfirmed(new ConfirmedPayment(INTENT, CLINIC, REQUEST, UUID.randomUUID(), 2, 15_000L, "MXN",
                        PAID_AT, "tx_1", false));

        JsonNode body = wire(published.get(0));

        assertEquals(Set.of("eventId", "clinicId", "requestId", "intentId", "attemptNumber", "amountCents", "paidAt",
                "occurredAt"), fieldNames(body));
        assertEquals(DeterministicIds.confirmedEventId(INTENT).toString(), body.get("eventId").asText());
        assertEquals(INTENT.toString(), body.get("intentId").asText());
        assertEquals(REQUEST.toString(), body.get("requestId").asText());
        assertEquals(CLINIC.toString(), body.get("clinicId").asText());
        assertTrue(body.get("attemptNumber").isInt());
        assertEquals(2, body.get("attemptNumber").asInt());
        assertTrue(body.get("amountCents").isIntegralNumber(), "centavos enteros, nunca decimales");
        assertEquals(15_000L, body.get("amountCents").asLong());
        for (String forbidden : List.of("patientId", "patientName", "patientHmac", "phone", "email", "tokens")) {
            assertFalse(body.has(forbidden), forbidden);
        }
    }

    @Test
    void confirmedRoundTripsIntoTheRecordThatAutomationAndCashConsume() throws Exception {
        List<Object> published = new ArrayList<>();
        new OutboxPaymentEvents((key, payload) -> published.add(payload), Clock.fixed(NOW, ZoneOffset.UTC))
                .enqueueConfirmed(new ConfirmedPayment(INTENT, CLINIC, REQUEST, null, 1, 15_000L, "MXN", PAID_AT,
                        "tx_1", false));
        Message message = converter.toMessage(published.get(0), new MessageProperties());
        message.getMessageProperties().getHeaders().remove("__TypeId__");

        Object read = converter.fromMessage(message, new ParameterizedTypeReference<PaymentCodiConfirmedEvent>() { });

        assertEquals(published.get(0), read);
        assertEquals(DomainEventRoutingKeys.PAYMENT_CODI_CONFIRMED, "payment.codi.confirmed");
    }

    @Test
    void theFraudAssessmentRequestOnTheWireMatchesTheFrozenSchema() throws Exception {
        FraudAssessmentPort.FraudAssessmentRequested requested = new FraudAssessmentPort.FraudAssessmentRequested("1.0",
                DeterministicIds.requestedEventId(INTENT, "tx_1"), OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC),
                "POST_WEBHOOK", CLINIC, INTENT, "tx_1", "msg_1", FraudAssessmentPort.Channel.QR, 15_000L, 15_000L,
                "MXN", FraudAssessmentPort.IntentStatus.ISSUED,
                OffsetDateTime.ofInstant(PAID_AT.plusSeconds(60), ZoneOffset.UTC),
                OffsetDateTime.ofInstant(PAID_AT, ZoneOffset.UTC), true,
                "d47fa2a6db32613347f906babf5a64373fce80dfb5e5741ab304c53822e46cd3",
                new FraudAssessmentPort.PostSignals(0, 1, 45_000L));

        JsonNode body = wire(FraudAssessmentRequestedMessage.from(requested));

        JsonNode schema = json.readTree(Files.readAllBytes(contracts().resolve("schemas/fraud-assessment-requested.schema.json")));
        assertEquals(fieldNames(schema.get("properties")), fieldNames(body), "mismos campos que el esquema");
        Set<String> required = new HashSet<>();
        schema.get("required").forEach(n -> required.add(n.asText()));
        assertTrue(fieldNames(body).containsAll(required));
        assertEquals(fieldNames(schema.at("/properties/signals/properties")), fieldNames(body.get("signals")));
        for (String instant : List.of("occurredAt", "intentExpiresAt", "paidAt")) {
            assertTrue(body.get(instant).isTextual(), instant + " debe ser ISO-8601 (el contrato exige date-time)");
            assertEquals(OffsetDateTime.parse(body.get(instant).asText()).toInstant().getEpochSecond(),
                    switch (instant) {
                        case "occurredAt" -> NOW.getEpochSecond();
                        case "intentExpiresAt" -> PAID_AT.plusSeconds(60).getEpochSecond();
                        default -> PAID_AT.getEpochSecond();
                    }, instant);
        }
        for (String cents : List.of("expectedAmountCents", "paidAmountCents")) {
            assertTrue(body.get(cents).isIntegralNumber(), cents);
        }
        assertTrue(body.get("holdStillValid").isBoolean());
        assertTrue(body.get("patientHmac").asText().matches("[0-9a-f]{64}"));
        assertEquals("POST_WEBHOOK", body.get("stage").asText());
        assertEquals("1.0", body.get("schemaVersion").asText());
        assertEquals("MXN", body.get("currency").asText());
    }

    @Test
    void anInstantWithZeroSecondsStillCarriesTheSecondsSoStrictParsersAcceptIt() throws Exception {
        Instant onTheMinute = Instant.parse("2026-12-14T15:35:00Z");
        FraudAssessmentPort.FraudAssessmentRequested requested = new FraudAssessmentPort.FraudAssessmentRequested("1.0",
                UUID.randomUUID(), OffsetDateTime.ofInstant(onTheMinute, ZoneOffset.UTC), "POST_WEBHOOK", CLINIC, INTENT,
                "tx_1", "msg_1", FraudAssessmentPort.Channel.PUSH, 1L, 1L, "MXN",
                FraudAssessmentPort.IntentStatus.EXPIRED, OffsetDateTime.ofInstant(onTheMinute, ZoneOffset.UTC),
                OffsetDateTime.ofInstant(onTheMinute, ZoneOffset.UTC), false,
                "d47fa2a6db32613347f906babf5a64373fce80dfb5e5741ab304c53822e46cd3",
                new FraudAssessmentPort.PostSignals(0, 0, 0L));

        JsonNode body = wire(FraudAssessmentRequestedMessage.from(requested));

        assertEquals("2026-12-14T15:35:00Z", body.get("occurredAt").asText());
    }

    @Test
    void theCompletedFixturesDeserializeWithTheListenerConverterEvenIfPythonAddsFractions() throws Exception {
        for (String name : List.of("allow", "review", "block")) {
            byte[] bytes = Files.readAllBytes(contracts().resolve("fixtures/fraud-assessment-completed." + name + ".json"));
            Message message = new Message(bytes, new MessageProperties());
            message.getMessageProperties().setContentType("application/json");

            FraudAssessmentPort.FraudAssessmentCompleted completed = (FraudAssessmentPort.FraudAssessmentCompleted)
                    converter.fromMessage(message, new ParameterizedTypeReference<FraudAssessmentPort.FraudAssessmentCompleted>() { });

            assertEquals("POST_WEBHOOK", completed.stage(), name);
            assertEquals(FraudAssessmentPort.Decision.valueOf(name.toUpperCase()), completed.decision(), name);
        }
    }

    private static Set<String> fieldNames(JsonNode node) {
        Set<String> names = new HashSet<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }
}
