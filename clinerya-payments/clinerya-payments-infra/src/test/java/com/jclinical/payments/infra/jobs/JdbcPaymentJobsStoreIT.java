package com.jclinical.payments.infra.jobs;

import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import com.jclinical.payments.domain.jobs.JobIntent;
import com.jclinical.payments.domain.jobs.MissedPayment;
import com.jclinical.payments.domain.jobs.StatusStat;
import com.jclinical.payments.domain.pey.PeyChargeMode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * B12 contra PostgreSQL real: consultas de candidatos (fronteras exactas), CAS, bloqueos por la bandeja e insercion
 * idempotente de pagos recuperados. Opcional: solo corre con {@code PAYMENTS_IT_JDBC_URL} (base desechable: BORRA
 * intents, bandeja y outbox). Ver {@code tools/migrations/payments_b12_jobs_it.sh}.
 */
@EnabledIfEnvironmentVariable(named = "PAYMENTS_IT_JDBC_URL", matches = ".+")
class JdbcPaymentJobsStoreIT {

    private static final UUID CLINIC = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final String HMAC = "d47fa2a6db32613347f906babf5a64373fce80dfb5e5741ab304c53822e46cd3";
    private static final Instant T0 = Instant.parse("2026-01-01T00:00:00Z");

    private JdbcTemplate jdbc;
    private JdbcPaymentJobsStore store;

    @BeforeEach
    void setUp() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(System.getenv("PAYMENTS_IT_JDBC_URL"),
                System.getenv().getOrDefault("PAYMENTS_IT_JDBC_USER", "postgres"),
                System.getenv().getOrDefault("PAYMENTS_IT_JDBC_PASSWORD", "")));
        for (String table : new String[]{"messaging.outbox_events", "payments.payment_review_case_log",
                "payments.payment_review_cases", "payments.payment_transactions", "payments.fraud_reviews",
                "payments.pey_webhook_inbox", "payments.payment_intents"}) {
            jdbc.update("DELETE FROM " + table);
        }
        store = new JdbcPaymentJobsStore(jdbc);
    }

    private UUID seed(String status, Instant updatedAt, String chargeId, Instant expiresAt, String channel) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO payments.payment_intents (id, clinic_id, doctor_staff_id, appointment_request_id, hold_id,
                    patient_id, patient_hmac, channel, status, amount_cents, attempt_number, pey_charge_id, expires_at,
                    updated_at)
                VALUES (?, ?, gen_random_uuid(), gen_random_uuid(), gen_random_uuid(), gen_random_uuid(), ?, ?, ?,
                    15000, 1, ?, ?, ?)
                """, id, CLINIC, HMAC, channel, status, chargeId, expiresAt == null ? null : Timestamp.from(expiresAt),
                Timestamp.from(updatedAt));
        return id;
    }

    private UUID seed(String status, Instant updatedAt) {
        return seed(status, updatedAt, null, null, "QR");
    }

    private void inbox(String webhookId, String status, String chargeId, UUID intentRef, String rawBody) {
        boolean parsed = !"UNPARSEABLE".equals(status);
        jdbc.update("""
                INSERT INTO payments.pey_webhook_inbox (webhook_id, webhook_timestamp, event_type, transaction_id,
                    charge_id, raw_body, status, received_at, intent_ref, payment_intent_id)
                VALUES (?, now(), ?, ?, ?, ?, ?, now(), ?, ?)
                """, webhookId, parsed ? "codi.qr.payment_received" : null, parsed ? "tx_" + webhookId : null,
                chargeId, rawBody, status, intentRef, "PROCESSED".equals(status) ? intentRef : null);
    }

    // ------------------------------------------------------------------ findStale / findIssuedExpiredBefore

    @Test
    void findStaleIsStrictOnTheCutoffFiltersByStatusAndReturnsTheOldestFirstWithinTheLimit() {
        Instant cutoff = T0;
        UUID onTheEdge = seed("ISSUING", cutoff);
        UUID justOlder = seed("ISSUING", cutoff.minusMillis(1));
        UUID older = seed("ISSUING", cutoff.minusSeconds(300));
        UUID otherStatus = seed("ASSESSING", cutoff.minusSeconds(600));
        UUID newer = seed("ISSUING", cutoff.plusSeconds(5));

        List<JobIntent> found = store.findStale(PaymentIntentStatus.ISSUING, cutoff, 10);

        assertEquals(List.of(older, justOlder), found.stream().map(JobIntent::id).toList());
        assertEquals(List.of(older), store.findStale(PaymentIntentStatus.ISSUING, cutoff, 1).stream().map(JobIntent::id).toList());
        assertFalse(found.stream().anyMatch(i -> i.id().equals(onTheEdge) || i.id().equals(newer) || i.id().equals(otherStatus)));
        JobIntent mapped = found.get(0);
        assertEquals(CLINIC, mapped.clinicId());
        assertEquals(1, mapped.attemptNumber());
        assertEquals(PeyChargeMode.QR, mapped.channel());
        assertEquals(cutoff.minusSeconds(300), mapped.updatedAt());
        assertNull(mapped.chargeId());
    }

    @Test
    void findStaleMapsTheChargeTheChannelAndTheExpiry() {
        Instant expires = T0.minusSeconds(900);
        UUID id = seed("EXPIRED", T0.minusSeconds(100), "qr_1", expires, "PUSH");

        JobIntent mapped = store.findStale(PaymentIntentStatus.EXPIRED, T0, 5).get(0);

        assertEquals(id, mapped.id());
        assertEquals("qr_1", mapped.chargeId());
        assertEquals(expires, mapped.expiresAt());
        assertEquals(PeyChargeMode.PUSH, mapped.channel());
    }

    @Test
    void findIssuedExpiredBeforeIsStrictAndOnlyLooksAtIssued() {
        Instant cutoff = T0;
        seed("ISSUED", T0, "edge", cutoff, "QR");
        UUID due = seed("ISSUED", T0, "due", cutoff.minusMillis(1), "QR");
        UUID dueOlder = seed("ISSUED", T0, "older", cutoff.minusSeconds(60), "QR");
        seed("EXPIRED", T0, "other", cutoff.minusSeconds(60), "QR");
        seed("ISSUED", T0, "live", cutoff.plusSeconds(60), "QR");

        List<JobIntent> found = store.findIssuedExpiredBefore(cutoff, 10);

        assertEquals(List.of(dueOlder, due), found.stream().map(JobIntent::id).toList());
    }

    // ------------------------------------------------------------------ transition

    @Test
    void transitionIsACompareAndSetThatStoresTheReasonAndOnlyOneCallerWins() {
        UUID id = seed("ISSUING", T0.minusSeconds(600));
        long versionBefore = jdbc.queryForObject("SELECT version FROM payments.payment_intents WHERE id = ?", Long.class, id);

        assertTrue(store.transition(id, PaymentIntentStatus.ISSUING, PaymentIntentStatus.UNKNOWN, "ISSUING_ORPHANED"));
        assertFalse(store.transition(id, PaymentIntentStatus.ISSUING, PaymentIntentStatus.UNKNOWN, "ISSUING_ORPHANED"));

        Map<String, Object> row = jdbc.queryForMap("SELECT status, failure_reason, version, updated_at FROM payments.payment_intents WHERE id = ?", id);
        assertEquals("UNKNOWN", row.get("status"));
        assertEquals("ISSUING_ORPHANED", row.get("failure_reason"));
        assertEquals(versionBefore + 1, ((Number) row.get("version")).longValue());
        assertTrue(((Timestamp) row.get("updated_at")).toInstant().isAfter(T0), "updated_at pasa a ser la entrada al estado");
    }

    @Test
    void transitionOnAnIntentThatMovedOnLosesAndWritesNothing() {
        UUID id = seed("RISK_PENDING", T0.minusSeconds(600));
        jdbc.update("UPDATE payments.payment_intents SET status = 'REVIEW_REQUIRED', failure_reason = 'FRAUD_REVIEW' WHERE id = ?", id);

        assertFalse(store.transition(id, PaymentIntentStatus.RISK_PENDING, PaymentIntentStatus.REVIEW_REQUIRED, "FRAUD_TIMEOUT"));

        assertEquals("FRAUD_REVIEW", jdbc.queryForObject("SELECT failure_reason FROM payments.payment_intents WHERE id = ?", String.class, id));
    }

    // ------------------------------------------------------------------ hasUnresolvedInbox

    @Test
    void receivedAndFailedRowsForTheChargeOrTheIntentBlockButProcessedDuplicateAndOtherChargesDoNot() {
        UUID id = seed("ISSUED", T0, "qr_1", T0.minusSeconds(900), "QR");
        assertFalse(store.hasUnresolvedInbox(id, "qr_1"));

        inbox("w_processed", "PROCESSED", "qr_1", id, "{}");
        inbox("w_dup", "DUPLICATE", "qr_1", id, "{}");
        inbox("w_other_charge", "RECEIVED", "qr_other", UUID.randomUUID(), "{}");
        assertFalse(store.hasUnresolvedInbox(id, "qr_1"));

        inbox("w_received", "RECEIVED", "qr_1", null, "{}");
        assertTrue(store.hasUnresolvedInbox(id, "qr_1"));
        jdbc.update("DELETE FROM payments.pey_webhook_inbox WHERE webhook_id = 'w_received'");
        assertFalse(store.hasUnresolvedInbox(id, "qr_1"));

        inbox("w_failed", "FAILED", null, id, "{}");
        assertTrue(store.hasUnresolvedInbox(id, "qr_1"), "una fila FAILED vinculada por intent_ref tambien bloquea");
        assertTrue(store.hasUnresolvedInbox(id, null));
    }

    @Test
    void inboxRowsOfAnotherClinicNeverBlockTheClosureOfAnIntent() {
        UUID id = seed("ISSUED", T0, "qr_9", T0.minusSeconds(900), "QR");
        UUID other = UUID.randomUUID();
        inbox("w_foreign_failed", "FAILED", "qr_9", id, "{}");
        jdbc.update("UPDATE payments.pey_webhook_inbox SET clinic_id = ? WHERE webhook_id = 'w_foreign_failed'", other);
        inbox("w_foreign_unparseable", "UNPARSEABLE", null, null, "{\"chargeId\":\"qr_9\"}");
        jdbc.update("UPDATE payments.pey_webhook_inbox SET clinic_id = ? WHERE webhook_id = 'w_foreign_unparseable'", other);
        assertFalse(store.hasUnresolvedInbox(id, "qr_9"),
                "un aviso rechazado de otra clinica no debe aplazar para siempre el cierre de este intent");

        inbox("w_own", "RECEIVED", "qr_9", null, "{}");
        jdbc.update("UPDATE payments.pey_webhook_inbox SET clinic_id = ? WHERE webhook_id = 'w_own'", CLINIC);
        assertTrue(store.hasUnresolvedInbox(id, "qr_9"));
        jdbc.update("DELETE FROM payments.pey_webhook_inbox WHERE webhook_id = 'w_own'");

        inbox("w_legacy", "RECEIVED", "qr_9", null, "{}");
        assertTrue(store.hasUnresolvedInbox(id, "qr_9"), "las filas historicas sin clinica siguen bloqueando");
    }

    @Test
    void anUnparseableRowBlocksOnlyWhenItsBodyMentionsTheChargeOrTheIntent() {
        UUID id = seed("ISSUED", T0, "qr_77", T0.minusSeconds(900), "QR");
        inbox("w_garbage", "UNPARSEABLE", null, null, "esto no es json de otro cobro");
        assertFalse(store.hasUnresolvedInbox(id, "qr_77"));

        inbox("w_mentions_charge", "UNPARSEABLE", null, null, "{\"data\": {\"id\": \"qr_77\" ");
        assertTrue(store.hasUnresolvedInbox(id, "qr_77"));
        jdbc.update("DELETE FROM payments.pey_webhook_inbox WHERE webhook_id = 'w_mentions_charge'");

        inbox("w_mentions_intent", "UNPARSEABLE", null, null, "{\"externalMetadata\":{\"intentId\":\"" + id + "\"");
        assertTrue(store.hasUnresolvedInbox(id, "qr_77"));
    }

    @Test
    void theChargeIdIsMatchedLiterallyNotAsALikePattern() {
        UUID id = seed("ISSUED", T0, "a%b_c", T0.minusSeconds(900), "QR");
        inbox("w_garbage", "UNPARSEABLE", null, null, "aXXbYc");

        assertFalse(store.hasUnresolvedInbox(id, "a%b_c"));
    }

    // ------------------------------------------------------------------ recordMissedPayment

    private MissedPayment missed(UUID intent, String tx) {
        return new MissedPayment(intent, "qr_1", tx, 15_000L, T0.minusSeconds(400), "codi.qr.payment_received", T0);
    }

    @Test
    void aMissedPaymentEntersTheInboxAsReceivedWithTheFieldsB8NeedsAndIsInsertedOnlyOnce() {
        UUID id = seed("ISSUED", T0, "qr_1", T0.minusSeconds(900), "QR");

        assertTrue(store.recordMissedPayment(missed(id, "tx_1")));
        assertFalse(store.recordMissedPayment(missed(id, "tx_1")));

        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM payments.pey_webhook_inbox");
        assertEquals("RECEIVED", row.get("status"));
        assertEquals("codi.qr.payment_received", row.get("event_type"));
        assertEquals("tx_1", row.get("transaction_id"));
        assertEquals("qr_1", row.get("charge_id"));
        assertEquals(15_000L, ((Number) row.get("paid_amount_cents")).longValue());
        assertEquals(T0.minusSeconds(400), ((Timestamp) row.get("paid_at")).toInstant());
        assertEquals(id, row.get("intent_ref"));
        assertEquals("b12-reconcile-tx_1", row.get("webhook_id"));
        assertEquals(0, ((Number) row.get("attempts")).intValue());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM payments.pey_webhook_inbox", Integer.class));
        assertFalse(row.get("raw_body").toString().contains("qr_1"), "el cuerpo sintetico no lleva datos del pago");
    }

    @Test
    void aTransactionTheRealWebhookAlreadyBroughtIsNeverInsertedAgainNorMarkedAsDuplicate() {
        UUID id = seed("ISSUED", T0, "qr_1", T0.minusSeconds(900), "QR");
        jdbc.update("""
                INSERT INTO payments.pey_webhook_inbox (webhook_id, webhook_timestamp, event_type, transaction_id,
                    charge_id, raw_body, status, received_at)
                VALUES ('msg_real', now(), 'codi.qr.payment_received', 'tx_1', 'qr_1', '{}', 'RECEIVED', now())
                """);

        assertFalse(store.recordMissedPayment(missed(id, "tx_1")));

        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM payments.pey_webhook_inbox", Integer.class));
    }

    // ------------------------------------------------------------------ statusStats

    @Test
    void statusStatsCountsEveryStatusAndKnowsTheOldestEntry() {
        seed("UNKNOWN", T0.minusSeconds(500));
        seed("UNKNOWN", T0.minusSeconds(900));
        seed("RISK_PENDING", T0.minusSeconds(10));
        seed("CLOSED", T0.minusSeconds(86_400));

        Map<PaymentIntentStatus, StatusStat> stats = store.statusStats();

        assertEquals(new StatusStat(2, T0.minusSeconds(900)), stats.get(PaymentIntentStatus.UNKNOWN));
        assertEquals(new StatusStat(1, T0.minusSeconds(10)), stats.get(PaymentIntentStatus.RISK_PENDING));
        assertEquals(1, stats.get(PaymentIntentStatus.CLOSED).count());
        assertNull(stats.get(PaymentIntentStatus.ISSUING));
    }
}
