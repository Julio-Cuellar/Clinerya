package com.jclinical.payments.infra.adapters.out.persistence;

import com.jclinical.payments.domain.fraud.FraudAssessmentPort.Decision;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort.PreQrReason;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort.PreQrResponse;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort.PreQrSignals;
import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import com.jclinical.payments.domain.issuance.ConsumedCommand;
import com.jclinical.payments.domain.issuance.CreateOutcome;
import com.jclinical.payments.domain.issuance.IssuanceIntent;
import com.jclinical.payments.domain.issuance.IssuanceOutcomes;
import com.jclinical.payments.domain.pey.PeyChargeMode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * B6/B6b contra PostgreSQL real (M2 + M-unknown + {@code V20261213_1000}). Opcional: solo corre con
 * {@code PAYMENTS_IT_JDBC_URL} (y {@code PAYMENTS_IT_JDBC_USER}/{@code PAYMENTS_IT_JDBC_PASSWORD}); usar una base
 * desechable (borra intents, revisiones y comandos). Surefire no ejecuta los {@code *IT} por defecto: correr con
 * {@code -Dtest=JdbcIssuanceStoreIT}.
 */
@EnabledIfEnvironmentVariable(named = "PAYMENTS_IT_JDBC_URL", matches = ".+")
class JdbcIssuanceStoreIT {

    private static final UUID CLINIC = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final UUID DOCTOR = UUID.fromString("70000000-0000-0000-0000-000000000001");
    private static final UUID REQUEST = UUID.fromString("30000000-0000-0000-0000-000000000001");
    private static final UUID HOLD = UUID.fromString("60000000-0000-0000-0000-000000000001");
    private static final UUID PATIENT = UUID.fromString("80000000-0000-0000-0000-000000000001");
    private static final UUID INTENT = UUID.fromString("10000000-0000-0000-0000-0000000000a1");
    private static final UUID EVENT = UUID.fromString("a0000000-0000-0000-0000-000000000001");
    private static final String HMAC = "a".repeat(64);

    private JdbcTemplate jdbc;
    private JdbcIssuanceStore store;

    @BeforeEach
    void setUp() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(System.getenv("PAYMENTS_IT_JDBC_URL"),
                System.getenv().getOrDefault("PAYMENTS_IT_JDBC_USER", "postgres"),
                System.getenv().getOrDefault("PAYMENTS_IT_JDBC_PASSWORD", "")));
        jdbc.update("DELETE FROM payments.fraud_reviews");
        jdbc.update("DELETE FROM payments.payment_transactions");
        jdbc.update("DELETE FROM payments.payment_intents");
        jdbc.update("DELETE FROM payments.consumed_commands");
        store = new JdbcIssuanceStore(jdbc);
    }

    private IssuanceIntent intent(UUID id, UUID request, int attempt) {
        return new IssuanceIntent(id, CLINIC, DOCTOR, request, HOLD, attempt, 15_000L, PeyChargeMode.QR, 2, HMAC, "v1",
                PaymentIntentStatus.ASSESSING);
    }

    @Test
    void createIntentUsesTheRequestedInitialStatusAndFindByIdReadsIt() {
        IssuanceIntent queued = new IssuanceIntent(INTENT, CLINIC, DOCTOR, REQUEST, HOLD, 1, 15_000L,
                PeyChargeMode.QR, 2, HMAC, "v1", PaymentIntentStatus.QUEUED);
        assertEquals(CreateOutcome.CREATED, store.createIntent(queued, PATIENT, EVENT));
        assertEquals("QUEUED", jdbc.queryForObject("SELECT status FROM payments.payment_intents WHERE id = ?",
                String.class, INTENT));
        assertEquals(PaymentIntentStatus.QUEUED, store.findById(INTENT).orElseThrow().status());
        assertTrue(store.findById(UUID.randomUUID()).isEmpty());
    }

    @Test
    void aLate201CanOnlyMoveUnknownToIssued() {
        store.createIntent(intent(INTENT, REQUEST, 1), PATIENT, EVENT);
        assertFalse(store.markIssuedFromUnknown(INTENT, "IDC-late", Instant.parse("2026-12-14T16:15:00Z"), "qr", null));
        store.casStatus(INTENT, PaymentIntentStatus.ASSESSING, PaymentIntentStatus.ISSUING, null);
        store.casStatus(INTENT, PaymentIntentStatus.ISSUING, PaymentIntentStatus.UNKNOWN, null);
        assertTrue(store.markIssuedFromUnknown(INTENT, "IDC-late", Instant.parse("2026-12-14T16:15:00Z"), "qr", null));
        assertFalse(store.markIssuedFromUnknown(INTENT, "IDC-different", Instant.parse("2026-12-14T16:15:00Z"), "qr2", null));
        assertEquals("ISSUED", jdbc.queryForObject("SELECT status FROM payments.payment_intents WHERE id = ?",
                String.class, INTENT));
        assertEquals("IDC-late", jdbc.queryForObject("SELECT pey_charge_id FROM payments.payment_intents WHERE id = ?",
                String.class, INTENT));
    }

    @Test
    void claimCommandIsOnceOnlyAndResolveStoresTheOutcome() {
        assertTrue(store.claimCommand(EVENT, REQUEST));
        assertFalse(store.claimCommand(EVENT, REQUEST));
        assertEquals(IssuanceOutcomes.PROCESSING, store.findCommand(EVENT).orElseThrow().outcome());

        store.resolveCommand(EVENT, IssuanceOutcomes.REJECTED_EXPIRED, "REQUEST_EXPIRED");

        ConsumedCommand consumed = store.findCommand(EVENT).orElseThrow();
        assertEquals(IssuanceOutcomes.REJECTED_EXPIRED, consumed.outcome());
        assertEquals("REQUEST_EXPIRED", consumed.reason());
        assertEquals(REQUEST, consumed.requestId());
        assertTrue(store.findCommand(UUID.randomUUID()).isEmpty());
    }

    @Test
    void createIntentInsertsInAssessingAndClassifiesEveryConflict() {
        assertEquals(CreateOutcome.CREATED, store.createIntent(intent(INTENT, REQUEST, 1), PATIENT, EVENT));
        assertEquals("ASSESSING", jdbc.queryForObject("SELECT status FROM payments.payment_intents WHERE id = ?",
                String.class, INTENT));
        assertEquals("v1", jdbc.queryForObject("SELECT patient_hmac_kid FROM payments.payment_intents WHERE id = ?",
                String.class, INTENT));

        UUID other = UUID.randomUUID();
        UUID otherEvent = UUID.randomUUID();
        // otro intent vivo de la misma solicitud
        assertEquals(CreateOutcome.LIVE_INTENT_EXISTS, store.createIntent(intent(other, REQUEST, 2), PATIENT, otherEvent));
        // se libera el indice y se repite el numero de intento
        store.casStatus(INTENT, PaymentIntentStatus.ASSESSING, PaymentIntentStatus.ISSUE_FAILED, "RISK_BLOCKED");
        assertEquals(CreateOutcome.ATTEMPT_EXISTS, store.createIntent(intent(other, REQUEST, 1), PATIENT, otherEvent));
        // el id ya pertenece a otro intent
        assertEquals(CreateOutcome.INTENT_ID_IN_USE, store.createIntent(intent(INTENT, REQUEST, 2), PATIENT, otherEvent));
        // el evento origen ya creo un intent
        assertEquals(CreateOutcome.SOURCE_EVENT_EXISTS, store.createIntent(intent(other, REQUEST, 2), PATIENT, EVENT));
        // con el indice libre y datos nuevos si se crea el reintento
        assertEquals(CreateOutcome.CREATED, store.createIntent(intent(other, REQUEST, 2), PATIENT, otherEvent));
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM payments.payment_intents", Integer.class));
    }

    @Test
    void findBySourceEventReadsTheIntentBackWithoutThePatient() {
        store.createIntent(intent(INTENT, REQUEST, 1), PATIENT, EVENT);

        Optional<IssuanceIntent> found = store.findBySourceEvent(EVENT);

        assertTrue(found.isPresent());
        assertEquals(INTENT, found.get().id());
        assertEquals(PaymentIntentStatus.ASSESSING, found.get().status());
        assertEquals(15_000L, found.get().amountCents());
        assertEquals(PeyChargeMode.QR, found.get().channel());
        assertEquals(HMAC, found.get().patientHmac());
        assertEquals(HOLD, found.get().holdId());
        assertTrue(store.findBySourceEvent(UUID.randomUUID()).isEmpty());
    }

    @Test
    void casStatusOnlyMovesFromTheExpectedStateAndKeepsTheFailureReasonWhenNull() {
        store.createIntent(intent(INTENT, REQUEST, 1), PATIENT, EVENT);

        assertFalse(store.casStatus(INTENT, PaymentIntentStatus.ISSUING, PaymentIntentStatus.ISSUED, null));
        assertTrue(store.casStatus(INTENT, PaymentIntentStatus.ASSESSING, PaymentIntentStatus.ISSUING, null));
        assertFalse(store.casStatus(INTENT, PaymentIntentStatus.ASSESSING, PaymentIntentStatus.ISSUING, null));
        assertTrue(store.casStatus(INTENT, PaymentIntentStatus.ISSUING, PaymentIntentStatus.ISSUE_FAILED, "HOLD_EXPIRED"));
        assertEquals("HOLD_EXPIRED", jdbc.queryForObject(
                "SELECT failure_reason FROM payments.payment_intents WHERE id = ?", String.class, INTENT));
    }

    @Test
    void markIssuedPersistsTheQrImageBytesAndTheOldOverloadLeavesItNull() {
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3};
        Instant expires = Instant.parse("2026-12-14T16:15:00Z");
        store.createIntent(intent(INTENT, REQUEST, 1), PATIENT, EVENT);
        store.casStatus(INTENT, PaymentIntentStatus.ASSESSING, PaymentIntentStatus.ISSUING, null);

        assertTrue(store.markIssued(INTENT, "IDC-1", expires, "qr-text", png));

        assertTrue(java.util.Arrays.equals(png, jdbc.queryForObject(
                "SELECT qr_image FROM payments.payment_intents WHERE id = ?", byte[].class, INTENT)));

        UUID other = UUID.fromString("10000000-0000-0000-0000-0000000000a2");
        store.createIntent(intent(other, UUID.fromString("30000000-0000-0000-0000-000000000002"), 1), PATIENT,
                UUID.fromString("a0000000-0000-0000-0000-000000000002"));
        store.casStatus(other, PaymentIntentStatus.ASSESSING, PaymentIntentStatus.ISSUING, null);
        assertTrue(store.markIssued(other, "IDC-2", expires, "qr-text"));
        assertEquals(null, jdbc.queryForObject("SELECT qr_image FROM payments.payment_intents WHERE id = ?",
                byte[].class, other));
    }

    @Test
    void markIssuedPersistsTheChargeExpiryAndTheQrOnlyFromIssuing() {
        store.createIntent(intent(INTENT, REQUEST, 1), PATIENT, EVENT);
        Instant expires = Instant.parse("2026-12-14T16:15:00Z");

        assertFalse(store.markIssued(INTENT, "IDC-1", expires, "qr-text"));
        store.casStatus(INTENT, PaymentIntentStatus.ASSESSING, PaymentIntentStatus.ISSUING, null);
        assertTrue(store.markIssued(INTENT, "IDC-1", expires, "qr-text"));

        assertEquals("ISSUED", jdbc.queryForObject("SELECT status FROM payments.payment_intents WHERE id = ?",
                String.class, INTENT));
        assertEquals("IDC-1", jdbc.queryForObject("SELECT pey_charge_id FROM payments.payment_intents WHERE id = ?",
                String.class, INTENT));
        assertEquals("qr-text", jdbc.queryForObject("SELECT qr_payload FROM payments.payment_intents WHERE id = ?",
                String.class, INTENT));
        assertEquals(expires, jdbc.queryForObject("SELECT expires_at FROM payments.payment_intents WHERE id = ?",
                java.sql.Timestamp.class, INTENT).toInstant());
    }

    @Test
    void markCancelledWithChargeKeepsTheChargeForReconciliation() {
        store.createIntent(intent(INTENT, REQUEST, 1), PATIENT, EVENT);
        store.casStatus(INTENT, PaymentIntentStatus.ASSESSING, PaymentIntentStatus.ISSUING, null);

        assertTrue(store.markCancelledWithCharge(INTENT, "IDC-9", Instant.parse("2026-12-14T17:00:00Z"), "qr",
                "CHARGE_EXCEEDS_HOLD"));

        assertEquals("CANCELLED", jdbc.queryForObject("SELECT status FROM payments.payment_intents WHERE id = ?",
                String.class, INTENT));
        assertEquals("IDC-9", jdbc.queryForObject("SELECT pey_charge_id FROM payments.payment_intents WHERE id = ?",
                String.class, INTENT));
        assertEquals("CHARGE_EXCEEDS_HOLD", jdbc.queryForObject(
                "SELECT failure_reason FROM payments.payment_intents WHERE id = ?", String.class, INTENT));
    }

    @Test
    void attachChargeToUnknownOnlyWorksOnUnknownAndDoesNotChangeTheState() {
        store.createIntent(intent(INTENT, REQUEST, 1), PATIENT, EVENT);
        store.casStatus(INTENT, PaymentIntentStatus.ASSESSING, PaymentIntentStatus.ISSUING, null);
        assertFalse(store.attachChargeToUnknown(INTENT, "IDC-3", Instant.parse("2026-12-14T16:15:00Z"), "qr"));
        store.casStatus(INTENT, PaymentIntentStatus.ISSUING, PaymentIntentStatus.UNKNOWN, null);

        assertTrue(store.attachChargeToUnknown(INTENT, "IDC-3", Instant.parse("2026-12-14T16:15:00Z"), "qr"));

        assertEquals("UNKNOWN", jdbc.queryForObject("SELECT status FROM payments.payment_intents WHERE id = ?",
                String.class, INTENT));
        assertEquals("IDC-3", jdbc.queryForObject("SELECT pey_charge_id FROM payments.payment_intents WHERE id = ?",
                String.class, INTENT));
    }

    @Test
    void recordPreQrReviewIsIdempotentByRequestId() {
        store.createIntent(intent(INTENT, REQUEST, 1), PATIENT, EVENT);
        UUID requestId = UUID.fromString("90000000-0000-0000-0000-000000000009");
        PreQrResponse response = new PreQrResponse("1.0", UUID.randomUUID(), requestId, INTENT, "PRE_QR", Decision.BLOCK,
                80, "v1.0.0", List.of(PreQrReason.AMOUNT_OUTLIER_HIGH, PreQrReason.NEW_PATIENT_HIGH_AMOUNT),
                OffsetDateTime.of(2026, 12, 14, 16, 0, 0, 0, ZoneOffset.UTC));

        store.recordPreQrReview(INTENT, CLINIC, requestId, response);
        store.recordPreQrReview(INTENT, CLINIC, requestId, response);

        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM payments.fraud_reviews WHERE payment_intent_id = ?",
                Integer.class, INTENT));
        assertEquals("BLOCK", jdbc.queryForObject("SELECT decision FROM payments.fraud_reviews WHERE request_id = ?",
                String.class, requestId));
        assertEquals("{AMOUNT_OUTLIER_HIGH,NEW_PATIENT_HIGH_AMOUNT}", jdbc.queryForObject(
                "SELECT reason_codes::text FROM payments.fraud_reviews WHERE request_id = ?", String.class, requestId));
    }

    @Test
    void preQrSignalsCountOnlyThePatientAndClinicActivityInTheirWindows() {
        JdbcPreQrSignals signals = new JdbcPreQrSignals(jdbc);
        Instant now = Instant.now();
        insertIntent(UUID.randomUUID(), "ISSUED", now.minusSeconds(3600), 10_000);
        insertIntent(UUID.randomUUID(), "EXPIRED", now.minusSeconds(86_400L * 3), 20_000);
        insertIntent(UUID.randomUUID(), "PAID", now.minusSeconds(86_400L * 10), 30_000);
        insertIntent(UUID.randomUUID(), "ASSESSING", now.minusSeconds(60), 40_000);
        // otro paciente de la misma clinica: cuenta como actividad de clinica, no del paciente
        jdbc.update("""
                INSERT INTO payments.payment_intents (id, clinic_id, doctor_staff_id, appointment_request_id, patient_id,
                    patient_hmac, channel, status, amount_cents, created_at)
                VALUES (gen_random_uuid(), ?, ?, gen_random_uuid(), gen_random_uuid(), repeat('b', 64), 'QR', 'ISSUED', 50000, ?)
                """, CLINIC, DOCTOR, java.sql.Timestamp.from(now.minusSeconds(120)));

        PreQrSignals result = signals.signals(CLINIC, HMAC, UUID.randomUUID(), now);

        assertEquals(1, result.patientUnpaidIntents24h());
        assertEquals(1, result.patientExpiredHolds7d());
        assertEquals(1, result.patientPaidIntents30d());
        assertEquals(2, result.clinicActiveIntents10m());
        assertEquals(30_000L, result.clinicAvgDepositCents());
        assertFalse(result.isNewPatient());
        assertTrue(signals.signals(CLINIC, "c".repeat(64), UUID.randomUUID(), now).isNewPatient());
    }

    private void insertIntent(UUID id, String status, Instant createdAt, long amount) {
        jdbc.update("""
                INSERT INTO payments.payment_intents (id, clinic_id, doctor_staff_id, appointment_request_id, patient_id,
                    patient_hmac, channel, status, amount_cents, paid_amount_cents, paid_at, created_at)
                VALUES (?, ?, ?, gen_random_uuid(), ?, ?, 'QR', ?, ?, CASE WHEN ? = 'PAID' THEN ? END,
                    CASE WHEN ? = 'PAID' THEN now() END, ?)
                """, id, CLINIC, DOCTOR, PATIENT, HMAC, status, amount, status, amount, status,
                java.sql.Timestamp.from(createdAt));
    }
}
