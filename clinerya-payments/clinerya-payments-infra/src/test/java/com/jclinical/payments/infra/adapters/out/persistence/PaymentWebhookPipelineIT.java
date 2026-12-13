package com.jclinical.payments.infra.adapters.out.persistence;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.messaging.outbox.JdbcOutboxStore;
import com.jclinical.messaging.outbox.OutboxDomainEventPublisher;
import com.jclinical.payments.domain.agenda.HoldReadPort;
import com.jclinical.payments.domain.agenda.HoldStatus;
import com.jclinical.payments.domain.agenda.HoldView;
import com.jclinical.payments.domain.conflict.HardConflictService;
import com.jclinical.payments.domain.events.PaymentEventsPort;
import com.jclinical.payments.domain.events.SuspendedPayment;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort.Decision;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort.FraudAssessmentCompleted;
import com.jclinical.payments.domain.fraud.FraudCompletedService;
import com.jclinical.payments.domain.webhook.DispatchReport;
import com.jclinical.payments.domain.webhook.InboxEntry;
import com.jclinical.payments.domain.webhook.InboxResult;
import com.jclinical.payments.domain.webhook.WebhookProcessingService;
import com.jclinical.payments.infra.config.TransactionTemplateAtomic;
import com.jclinical.payments.infra.events.OutboxPaymentEvents;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;

/**
 * B8 + B9 de punta a punta contra PostgreSQL real con M2, M3, M-unknown, M-casos, B8 y el outbox (V56) aplicadas.
 * Opcional: solo corre con {@code PAYMENTS_IT_JDBC_URL} (y {@code PAYMENTS_IT_JDBC_USER}/{@code
 * PAYMENTS_IT_JDBC_PASSWORD}). Usar una base desechable: BORRA bandeja, intents, ledger, casos y outbox. Ver
 * {@code tools/migrations/payments_b8_b9_it.sh}.
 */
@EnabledIfEnvironmentVariable(named = "PAYMENTS_IT_JDBC_URL", matches = ".+")
class PaymentWebhookPipelineIT {

    private static final UUID CLINIC = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final UUID INTENT = UUID.fromString("10000000-0000-0000-0000-0000000000a1");
    private static final UUID REQUEST = UUID.fromString("30000000-0000-0000-0000-0000000000a1");
    private static final UUID HOLD = UUID.fromString("60000000-0000-0000-0000-0000000000a1");
    private static final String HMAC = "d47fa2a6db32613347f906babf5a64373fce80dfb5e5741ab304c53822e46cd3";
    private static final Instant NOW = Instant.parse("2026-12-14T15:30:00Z");
    private static final Instant EXPIRES = Instant.parse("2026-12-14T16:00:00Z");
    private static final Instant PAID_AT = Instant.parse("2026-12-14T15:29:05Z");
    private static final Set<String> SETTLED = Set.of("codi.qr.payment_received", "codi.pn.payment_received");

    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private JdbcTemplate jdbc;
    private JdbcPeyWebhookInbox inbox;
    private TransactionTemplateAtomic atomic;
    private WebhookProcessingService processing;
    private FraudCompletedService fraud;
    private PaymentEventsPort events;
    private OutboxPaymentEvents outbox;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(System.getenv("PAYMENTS_IT_JDBC_URL"),
                System.getenv().getOrDefault("PAYMENTS_IT_JDBC_USER", "postgres"),
                System.getenv().getOrDefault("PAYMENTS_IT_JDBC_PASSWORD", ""));
        jdbc = new JdbcTemplate(dataSource);
        for (String table : new String[]{"messaging.outbox_events", "payments.payment_refund_history",
                "payments.payment_refunds", "payments.payment_review_case_log", "payments.payment_review_cases",
                "payments.payment_transactions", "payments.fraud_reviews", "payments.pey_webhook_inbox",
                "payments.payment_intents"}) {
            jdbc.update("DELETE FROM " + table);
        }
        atomic = new TransactionTemplateAtomic(new DataSourceTransactionManager(dataSource));
        inbox = new JdbcPeyWebhookInbox(jdbc);
        outbox = new OutboxPaymentEvents(new OutboxDomainEventPublisher(new JdbcOutboxStore(jdbc), json, clock), clock);
        events = outbox;
        processing = processing(events);
        JdbcPaymentIntents intents = new JdbcPaymentIntents(jdbc);
        fraud = new FraudCompletedService(new JdbcFraudReviews(jdbc), intents, new JdbcPaymentLedger(jdbc),
                new JdbcIntentSettlement(jdbc), outbox, outbox, atomic);
    }

    private WebhookProcessingService processing(PaymentEventsPort eventsPort) {
        JdbcPaymentIntents intents = new JdbcPaymentIntents(jdbc);
        HoldReadPort holds = id -> new HoldView(id, HoldStatus.ACTIVE, EXPIRES);
        HardConflictService conflicts = new HardConflictService(new JdbcPaymentLedger(jdbc), intents,
                new JdbcReviewCases(jdbc), holds, atomic, clock, UUID::randomUUID);
        return new WebhookProcessingService(new JdbcWebhookDispatchInbox(jdbc, SETTLED), new JdbcIntentLinks(jdbc),
                intents, conflicts, new JdbcIntentSettlement(jdbc), new JdbcPostWebhookContext(jdbc), holds, eventsPort,
                atomic, clock, 3);
    }

    private void seedIntent(UUID id, String status, String chargeId) {
        jdbc.update("""
                INSERT INTO payments.payment_intents (id, clinic_id, doctor_staff_id, appointment_request_id, hold_id,
                    patient_id, patient_hmac, channel, status, amount_cents, attempt_number, pey_charge_id, expires_at)
                VALUES (?, ?, gen_random_uuid(), ?, ?, gen_random_uuid(), ?, 'QR', ?, 15000, 1, ?, ?)
                """, id, CLINIC, id.equals(INTENT) ? REQUEST : UUID.randomUUID(), HOLD, HMAC, status, chargeId,
                java.sql.Timestamp.from(EXPIRES));
    }

    private InboxResult receive(String webhookId, String transactionId, String chargeId, Long cents, UUID intentRef,
                                Instant paidAt) {
        return inbox.store(new InboxEntry(webhookId, NOW.minusSeconds(60), "codi.qr.payment_received", transactionId,
                chargeId, cents, "{\"raw\":\"" + webhookId + "\"}", true, NOW.minusSeconds(30), intentRef, paidAt));
    }

    private String intentStatus(UUID id) {
        return jdbc.queryForObject("SELECT status FROM payments.payment_intents WHERE id = ?", String.class, id);
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }

    private List<String> outboxKeys() {
        return jdbc.queryForList("SELECT routing_key FROM messaging.outbox_events ORDER BY seq", String.class);
    }

    private JsonNode outboxPayload(String routingKey) throws Exception {
        return json.readTree(jdbc.queryForObject(
                "SELECT payload FROM messaging.outbox_events WHERE routing_key = ?", String.class, routingKey));
    }

    private FraudAssessmentCompleted completed(Decision decision, UUID correlation) {
        return new FraudAssessmentCompleted("1.0", UUID.nameUUIDFromBytes(("completed:" + correlation).getBytes()), correlation,
                INTENT, CLINIC, "POST_WEBHOOK", decision, decision == Decision.ALLOW ? 0 : 55, "v1.0.0",
                decision == Decision.ALLOW ? List.of() : List.of(FraudAssessmentPort.PostReason.LATE_PAYMENT_AFTER_EXPIRY),
                OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC));
    }

    // ------------------------------------------------------------------ B8 + B9, camino feliz

    @Test
    void reprocessingAndFraudSignalsIgnoreSignedRowsFromADifferentClinic() throws Exception {
        UUID otherClinic = UUID.fromString("20000000-0000-0000-0000-000000000002");
        seedIntent(INTENT, "ISSUED", "qr_1");
        assertEquals(InboxResult.NEW, inbox.store(new InboxEntry("msg_foreign", NOW.minusSeconds(90),
                "codi.qr.payment_received", "tx_foreign", "qr_1", 15_000L, "{}", true,
                NOW.minusSeconds(60), null, PAID_AT, otherClinic)));
        assertEquals(InboxResult.NEW, receive("msg_1", "tx_1", "qr_1", 15_000L, INTENT, PAID_AT));

        var source = new JdbcInboxTransactionSource(jdbc, json, SETTLED);
        assertEquals(List.of("tx_1"), source.pending(10).stream().map(row -> row.transactionId()).toList());

        DispatchReport report = processing.processPending(10);

        assertEquals(1, report.failed());
        assertEquals(1, report.advanced());
        assertEquals("CLINIC_MISMATCH", jdbc.queryForObject(
                "SELECT last_error FROM payments.pey_webhook_inbox WHERE webhook_id = 'msg_foreign'", String.class));
        assertEquals(1, count("payments.payment_transactions"));
        assertEquals(0, outboxPayload("fraud.assessment.requested").path("signals")
                .path("previousWebhooksForIntent").asInt(-1));
    }

    @Test
    void theWholeFlowFromTheInboxToPaidWithTheConfirmedEventInTheOutbox() throws Exception {
        seedIntent(INTENT, "ISSUED", "qr_1");
        assertEquals(InboxResult.NEW, receive("msg_1", "tx_1", "qr_1", 15_000L, INTENT, PAID_AT));

        DispatchReport report = processing.processPending(10);

        assertEquals(1, report.advanced());
        assertEquals("RISK_PENDING", intentStatus(INTENT));
        assertEquals("PROCESSED", jdbc.queryForObject("SELECT status FROM payments.pey_webhook_inbox WHERE webhook_id = 'msg_1'", String.class));
        assertEquals(INTENT, jdbc.queryForObject("SELECT payment_intent_id FROM payments.pey_webhook_inbox WHERE webhook_id = 'msg_1'", UUID.class));
        assertEquals(1, count("payments.payment_transactions"));
        assertEquals(List.of("fraud.assessment.requested"), outboxKeys());
        JsonNode requested = outboxPayload("fraud.assessment.requested");
        assertEquals(INTENT.toString(), requested.get("paymentIntentId").asText());
        assertEquals("tx_1", requested.get("peyTransactionId").asText());
        assertEquals(15_000L, requested.get("paidAmountCents").asLong());
        assertEquals("QR", requested.get("channel").asText());
        assertEquals("ISSUED", requested.get("intentStatusAtWebhook").asText());
        assertEquals("2026-12-14T15:29:05Z", requested.get("paidAt").asText());
        assertTrue(requested.get("holdStillValid").asBoolean());
        assertEquals(HMAC, requested.get("patientHmac").asText());

        UUID correlation = UUID.fromString(requested.get("eventId").asText());
        assertEquals(FraudCompletedService.Outcome.PAID, fraud.onCompleted(completed(Decision.ALLOW, correlation)));

        assertEquals("PAID", intentStatus(INTENT));
        var paid = jdbc.queryForMap("SELECT pey_transaction_id, paid_amount_cents, paid_at, failure_reason FROM payments.payment_intents WHERE id = ?", INTENT);
        assertEquals("tx_1", paid.get("pey_transaction_id"));
        assertEquals(15_000L, ((Number) paid.get("paid_amount_cents")).longValue());
        assertEquals(PAID_AT, ((java.sql.Timestamp) paid.get("paid_at")).toInstant());
        assertNull(paid.get("failure_reason"));
        assertEquals(1, count("payments.payment_transactions"), "B9 no escribe el ledger");
        assertEquals(1, count("payments.fraud_reviews"));
        assertEquals(List.of("fraud.assessment.requested", "payment.codi.confirmed"), outboxKeys());
        JsonNode confirmed = outboxPayload("payment.codi.confirmed");
        assertEquals(INTENT.toString(), confirmed.get("intentId").asText());
        assertEquals(REQUEST.toString(), confirmed.get("requestId").asText());
        assertEquals(1, confirmed.get("attemptNumber").asInt());
        assertEquals(15_000L, confirmed.get("amountCents").asLong());
    }

    @Test
    void aRepeatedCompletedAndAReplayedWebhookLeaveExactlyOneOfEachEffect() throws Exception {
        seedIntent(INTENT, "ISSUED", "qr_1");
        receive("msg_1", "tx_1", "qr_1", 15_000L, INTENT, PAID_AT);
        assertEquals(InboxResult.REPLAY, receive("msg_1", "tx_1", "qr_1", 15_000L, INTENT, PAID_AT));
        processing.processPending(10);
        processing.processPending(10);
        UUID correlation = UUID.fromString(outboxPayload("fraud.assessment.requested").get("eventId").asText());

        fraud.onCompleted(completed(Decision.ALLOW, correlation));
        FraudCompletedService.Outcome again = fraud.onCompleted(completed(Decision.ALLOW, correlation));

        assertEquals(FraudCompletedService.Outcome.ALREADY_PROCESSED, again);
        assertEquals(List.of("fraud.assessment.requested", "payment.codi.confirmed"), outboxKeys());
        assertEquals(1, count("payments.fraud_reviews"));
        assertEquals(1, count("payments.payment_transactions"));
    }

    // ------------------------------------------------------------------ UNKNOWN por intentId

    @Test
    void anUnknownIntentIsLinkedByTheIntentIdOfTheMetadataAndTheChargeIsStored() {
        seedIntent(INTENT, "UNKNOWN", null);
        receive("msg_1", "tx_1", "qr_new", 15_000L, INTENT, PAID_AT);

        processing.processPending(10);

        assertEquals("RISK_PENDING", intentStatus(INTENT));
        assertEquals("qr_new", jdbc.queryForObject("SELECT pey_charge_id FROM payments.payment_intents WHERE id = ?", String.class, INTENT));
        assertEquals("PROCESSED", jdbc.queryForObject("SELECT status FROM payments.pey_webhook_inbox WHERE webhook_id = 'msg_1'", String.class));
        assertEquals(List.of("fraud.assessment.requested"), outboxKeys());
    }

    @Test
    void aWebhookBeforeTheChargeExistsStaysReceivedAndIsLinkedOnceIssued() {
        seedIntent(INTENT, "ISSUING", null);
        receive("msg_1", "tx_1", "qr_1", 15_000L, null, PAID_AT);

        DispatchReport first = processing.processPending(10);
        assertEquals(1, first.noIntent());
        assertEquals("RECEIVED", jdbc.queryForObject("SELECT status FROM payments.pey_webhook_inbox WHERE webhook_id = 'msg_1'", String.class));

        jdbc.update("UPDATE payments.payment_intents SET status = 'ISSUED', pey_charge_id = 'qr_1' WHERE id = ?", INTENT);
        DispatchReport second = processing.processPending(10);

        assertEquals(1, second.advanced());
        assertEquals("RISK_PENDING", intentStatus(INTENT));
    }

    // ------------------------------------------------------------------ dinero que no es PAID automático

    @Test
    void anUnknownAmountGoesToReviewWithNoLedgerRowAndASuspendedEvent() throws Exception {
        seedIntent(INTENT, "ISSUED", "qr_1");
        receive("msg_1", "tx_1", "qr_1", null, INTENT, PAID_AT);

        processing.processPending(10);

        assertEquals("REVIEW_REQUIRED", intentStatus(INTENT));
        assertEquals("AMOUNT_UNKNOWN", jdbc.queryForObject("SELECT failure_reason FROM payments.payment_intents WHERE id = ?", String.class, INTENT));
        assertEquals(0, count("payments.payment_transactions"));
        assertEquals(List.of("payment.codi.suspended"), outboxKeys());
        assertEquals("AMOUNT_UNKNOWN", outboxPayload("payment.codi.suspended").get("reason").asText());
    }

    @Test
    void aDifferentAmountGoesToReviewWithTheMoneyInTheLedger() {
        seedIntent(INTENT, "ISSUED", "qr_1");
        receive("msg_1", "tx_1", "qr_1", 14_999L, INTENT, PAID_AT);

        processing.processPending(10);

        assertEquals("REVIEW_REQUIRED", intentStatus(INTENT));
        assertEquals(1, count("payments.payment_transactions"));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM payments.payment_review_cases WHERE case_type = 'AMOUNT_MISMATCH'", Integer.class));
        assertEquals(List.of("payment.codi.suspended"), outboxKeys());
    }

    @Test
    void aSecondPaymentOfTheSameChargeIsADuplicateAndNeverAdvancesAgain() {
        seedIntent(INTENT, "ISSUED", "qr_1");
        receive("msg_1", "tx_1", "qr_1", 15_000L, INTENT, PAID_AT);
        receive("msg_2", "tx_2", "qr_1", 15_000L, INTENT, PAID_AT.plusSeconds(20));

        processing.processPending(10);

        assertEquals("RISK_PENDING", intentStatus(INTENT));
        assertEquals(2, count("payments.payment_transactions"));
        assertEquals("DUPLICATE", jdbc.queryForObject("SELECT transaction_class FROM payments.payment_transactions WHERE transaction_id = 'tx_2'", String.class));
        assertEquals(List.of("fraud.assessment.requested"), outboxKeys());
    }

    @Test
    void reviewAndBlockPersistTheChargeColumnsAndNeverConfirm() throws Exception {
        seedIntent(INTENT, "ISSUED", "qr_1");
        receive("msg_1", "tx_1", "qr_1", 15_000L, INTENT, PAID_AT);
        processing.processPending(10);
        UUID correlation = UUID.fromString(outboxPayload("fraud.assessment.requested").get("eventId").asText());

        assertEquals(FraudCompletedService.Outcome.REVIEW_REQUIRED, fraud.onCompleted(completed(Decision.BLOCK, correlation)));

        var row = jdbc.queryForMap("SELECT status, failure_reason, pey_transaction_id, paid_amount_cents FROM payments.payment_intents WHERE id = ?", INTENT);
        assertEquals("REVIEW_REQUIRED", row.get("status"));
        assertEquals("FRAUD_BLOCK", row.get("failure_reason"));
        assertEquals("tx_1", row.get("pey_transaction_id"));
        assertEquals(15_000L, ((Number) row.get("paid_amount_cents")).longValue());
        assertEquals(List.of("fraud.assessment.requested", "payment.codi.suspended"), outboxKeys());
    }

    // ------------------------------------------------------------------ atomicidad real (D-5)

    @Test
    void aFailureAfterEverythingWasWrittenRollsBackTheWholeTransaction() {
        seedIntent(INTENT, "ISSUED", "qr_1");
        receive("msg_1", "tx_1", "qr_1", 15_000L, INTENT, PAID_AT);
        PaymentEventsPort exploding = new PaymentEventsPort() {
            @Override
            public void enqueueFraudAssessmentRequested(FraudAssessmentPort.FraudAssessmentRequested event) {
                outbox.enqueueFraudAssessmentRequested(event);   // la fila del outbox SÍ se escribe...
                throw new IllegalStateException("falla a la mitad");   // ...y luego la transacción aborta
            }

            @Override
            public void enqueueSuspended(SuspendedPayment event) {
                outbox.enqueueSuspended(event);
            }
        };

        DispatchReport report = processing(exploding).processPending(10);

        assertEquals(1, report.failed());
        assertEquals("ISSUED", intentStatus(INTENT));
        assertEquals(0, count("payments.payment_transactions"), "ledger revertido");
        assertEquals(0, count("messaging.outbox_events"), "outbox revertido");
        assertEquals(0, count("payments.payment_review_cases"));
        var row = jdbc.queryForMap("SELECT status, attempts, last_error, payment_intent_id FROM payments.pey_webhook_inbox WHERE webhook_id = 'msg_1'");
        assertEquals("RECEIVED", row.get("status"));
        assertEquals(1, row.get("attempts"));
        assertEquals("IllegalStateException", row.get("last_error"));
        assertNull(row.get("payment_intent_id"));

        assertEquals(1, processing.processPending(10).advanced(), "el reintento completa exactamente una vez");
        assertEquals(List.of("fraud.assessment.requested"), outboxKeys());
    }

    @Test
    void aFailureInsideB9RollsBackTheReviewRowTheStateAndTheEvent() throws Exception {
        seedIntent(INTENT, "ISSUED", "qr_1");
        receive("msg_1", "tx_1", "qr_1", 15_000L, INTENT, PAID_AT);
        processing.processPending(10);
        UUID correlation = UUID.fromString(outboxPayload("fraud.assessment.requested").get("eventId").asText());
        FraudCompletedService exploding = new FraudCompletedService(new JdbcFraudReviews(jdbc), new JdbcPaymentIntents(jdbc),
                new JdbcPaymentLedger(jdbc), new JdbcIntentSettlement(jdbc), event -> {
            outbox.enqueueConfirmed(event);
            throw new IllegalStateException("falla a la mitad");
        }, outbox, atomic);

        assertThrows(IllegalStateException.class, () -> exploding.onCompleted(completed(Decision.ALLOW, correlation)));

        assertEquals("RISK_PENDING", intentStatus(INTENT));
        assertEquals(0, count("payments.fraud_reviews"));
        assertEquals(List.of("fraud.assessment.requested"), outboxKeys());
        assertEquals(FraudCompletedService.Outcome.PAID, fraud.onCompleted(completed(Decision.ALLOW, correlation)));
    }

    // ------------------------------------------------------------------ concurrencia

    @Test
    void twoDispatchersOnTheSameRowProduceExactlyOneEffect() throws Exception {
        seedIntent(INTENT, "ISSUED", "qr_1");
        receive("msg_1", "tx_1", "qr_1", 15_000L, INTENT, PAID_AT);
        ExecutorService pool = Executors.newFixedThreadPool(4);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<DispatchReport>> futures = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            Callable<DispatchReport> task = () -> {
                start.await();
                return processing.processPending(5);
            };
            futures.add(pool.submit(task));
        }
        start.countDown();
        int advanced = 0;
        for (Future<DispatchReport> future : futures) {
            advanced += future.get().advanced();
        }
        pool.shutdown();

        assertEquals(1, advanced);
        assertEquals(List.of("fraud.assessment.requested"), outboxKeys());
        assertEquals(1, count("payments.payment_transactions"));
        assertEquals("RISK_PENDING", intentStatus(INTENT));
    }

    // ------------------------------------------------------------------ señales del antifraude

    @Test
    void theContextCountsTheOtherPaymentsOfTheSamePatientInTheLast24Hours() {
        UUID other = UUID.fromString("10000000-0000-0000-0000-0000000000a2");
        seedIntent(INTENT, "ISSUED", "qr_1");
        seedIntent(other, "ISSUED", "qr_2");
        jdbc.update("UPDATE payments.payment_intents SET status = 'PAID', paid_at = ?, paid_amount_cents = 30000, pey_transaction_id = 'tx_other' WHERE id = ?",
                java.sql.Timestamp.from(NOW.minusSeconds(3600)), other);
        jdbc.update("""
                INSERT INTO payments.payment_transactions (transaction_id, intent_id, clinic_id, charge_id, amount_cents, currency, paid_at, transaction_class, source)
                VALUES ('tx_other', ?, ?, 'qr_2', 30000, 'MXN', ?, 'PRIMARY', 'WEBHOOK')
                """, other, CLINIC, java.sql.Timestamp.from(NOW.minusSeconds(3600)));
        receive("msg_1", "tx_1", "qr_1", 15_000L, INTENT, PAID_AT);

        var context = new JdbcPostWebhookContext(jdbc).load(INTENT, "msg_1", NOW);

        assertEquals(FraudAssessmentPort.Channel.QR, context.channel());
        assertEquals(HMAC, context.patientHmac());
        assertEquals(0, context.signals().previousWebhooksForIntent());
        assertEquals(1, context.signals().patientPaidIntents24h());
        assertEquals(15_000L, context.signals().clinicAvgDepositCents());
    }

    @Test
    void previousWebhooksCountsOnlyOtherTransactionsReceivedEarlierNotReNotifications() {
        seedIntent(INTENT, "ISSUED", "qr_1");
        receive("msg_1", "tx_1", "qr_1", 15_000L, INTENT, PAID_AT);
        receive("msg_1b", "tx_1", "qr_1", 15_000L, INTENT, PAID_AT);   // re-notificación de la misma transacción
        inbox.store(new InboxEntry("msg_2", NOW, "codi.qr.payment_received", "tx_2", "qr_1", 15_000L, "{}", true,
                NOW.plusSeconds(5), INTENT, PAID_AT));

        JdbcPostWebhookContext context = new JdbcPostWebhookContext(jdbc);

        assertEquals(0, context.load(INTENT, "msg_1", NOW).signals().previousWebhooksForIntent());
        assertEquals(1, context.load(INTENT, "msg_2", NOW).signals().previousWebhooksForIntent());
    }
}
