package com.jclinical.payments.infra.adapters.out.persistence;

import com.jclinical.payments.domain.digital.DigitalPaymentsFilter;
import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Instant;
import java.sql.Timestamp;
import java.util.Set;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Consultas de Pagos digitales contra PostgreSQL real y una base temporal aislada. */
@EnabledIfEnvironmentVariable(named = "AUTOMATION_IT_JDBC_URL", matches = ".+")
class JdbcDigitalPaymentsReaderIT {
    private static final UUID CLINIC_A = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final UUID CLINIC_B = UUID.fromString("20000000-0000-0000-0000-000000000002");
    private static final UUID PATIENT = UUID.fromString("80000000-0000-0000-0000-000000000001");
    private static final Instant CREATED = Instant.parse("2026-12-13T12:00:00Z");
    private JdbcTemplate jdbc;
    private JdbcDigitalPaymentsReader reader;

    @BeforeEach void setUp() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(System.getenv("AUTOMATION_IT_JDBC_URL"),
                System.getenv().getOrDefault("AUTOMATION_IT_JDBC_USER", "postgres"),
                System.getenv().getOrDefault("AUTOMATION_IT_JDBC_PASSWORD", "")));
        jdbc.update("DELETE FROM payments.payment_review_case_log");
        jdbc.update("DELETE FROM payments.payment_review_cases");
        jdbc.update("DELETE FROM payments.payment_transactions");
        jdbc.update("DELETE FROM payments.fraud_reviews");
        jdbc.update("DELETE FROM payments.pey_webhook_inbox WHERE webhook_id='webhook-test'");
        jdbc.update("DELETE FROM payments.payment_intents");
        reader = new JdbcDigitalPaymentsReader(jdbc);
        seed(UUID.fromString("10000000-0000-0000-0000-000000000001"), CLINIC_A, "ISSUED", PATIENT, 1000, "safe");
        seed(UUID.fromString("10000000-0000-0000-0000-000000000002"), CLINIC_A, "UNKNOWN", PATIENT, 2000, "qr_payload-secret");
        seed(UUID.fromString("10000000-0000-0000-0000-000000000003"), CLINIC_B, "UNKNOWN", PATIENT, 2000, "other-clinic");
    }

    @Test void appliesCombinedFiltersAndStablePagination() {
        var filter = new DigitalPaymentsFilter(Set.of(PaymentIntentStatus.UNKNOWN), CREATED.minusSeconds(1),
                CREATED.plusSeconds(1), 1500L, 2500L, PATIENT,
                UUID.fromString("40000000-0000-0000-0000-000000000002"), true, 0, 1);
        var page = reader.list(CLINIC_A, filter);
        assertEquals(1, page.total());
        assertEquals(1, page.rows().size());
        assertEquals(2000, page.rows().getFirst().amountCents());
        var nextPage = reader.list(CLINIC_A, new DigitalPaymentsFilter(Set.of(), null, null, null, null,
                null, null, false, 1, 1));
        assertEquals(2, nextPage.total());
        assertEquals(1, nextPage.rows().size());
    }

    @Test void summaryAndDetailStayWithinClinicAndNeverExposeSecrets() {
        assertEquals(1, reader.summary(CLINIC_A).byStatus().get(PaymentIntentStatus.UNKNOWN));
        assertEquals(0, reader.summary(CLINIC_A).openCases());
        var detail = reader.detail(CLINIC_A, UUID.fromString("10000000-0000-0000-0000-000000000002")).orElseThrow();
        String rendered = detail.toString() + detail.timeline();
        assertFalse(rendered.contains("qr_payload-secret"));
        assertFalse(rendered.contains("raw_body"));
        assertFalse(rendered.contains("other-clinic"));
        assertTrue(reader.detail(CLINIC_A, UUID.fromString("10000000-0000-0000-0000-000000000003")).isEmpty());
    }

    @Test void summaryCountsClinicJobsAndDetailIncludesSafeTimelineSources() {
        UUID issued = UUID.fromString("10000000-0000-0000-0000-000000000001");
        UUID unknown = UUID.fromString("10000000-0000-0000-0000-000000000002");
        insertJob(issued, CLINIC_A, "READY");
        insertJob(unknown, CLINIC_A, "LEASED");
        UUID caseId = UUID.randomUUID();
        jdbc.update("INSERT INTO payments.payment_review_cases (id, clinic_id, intent_id, case_type) VALUES (?, ?, ?, 'MANUAL_REVIEW')",
                caseId, CLINIC_A, unknown);
        jdbc.update("INSERT INTO payments.payment_review_case_log (case_id, action, from_status, to_status) VALUES (?, 'CASE_OPENED', NULL, 'OPEN')",
                caseId);
        jdbc.update("INSERT INTO payments.payment_issuance_receipts (intent_id, charge_id, qr_payload, conservative_expires_at, received_at, response_hash) " +
                        "VALUES (?, 'IDC-FULL-SECRET', 'qrString-secret', ?, ?, ?)", unknown, Timestamp.from(CREATED.plusSeconds(600)),
                Timestamp.from(CREATED.plusSeconds(1)), "a".repeat(64));
        new JdbcPeyCallEvidence(jdbc.getDataSource()).record(new com.jclinical.payments.domain.pey.PeyCallEvidence(
                UUID.randomUUID(), CLINIC_A, unknown, com.jclinical.payments.domain.pey.PeyCallEvidence.Operation.CREATE_QR,
                CREATED.plusSeconds(2), 22, 429, com.jclinical.payments.domain.pey.PeyCallEvidence.Outcome.UNKNOWN,
                "PEY_RATE_LIMITED", "qrString=hidden 5512345678 test@example.com", null, null, "0002"));
        jdbc.update("INSERT INTO payments.pey_webhook_inbox (webhook_id, webhook_timestamp, event_type, transaction_id, charge_id, " +
                        "raw_body, status, clinic_id, payment_intent_id) VALUES ('webhook-test', ?, 'codi.qr.payment_received', 'tx-test', ?, 'raw_body-secret', 'PROCESSED', ?, ?)",
                Timestamp.from(CREATED.plusSeconds(3)), "CHARGE-SECRET-0002", CLINIC_A, unknown);
        jdbc.update("INSERT INTO payments.fraud_reviews (id, payment_intent_id, clinic_id, stage, request_id, decision, score, " +
                        "reason_codes, policy_version, schema_version, evaluated_at) VALUES (?, ?, ?, 'PRE_QR', ?, 'REVIEW', 45, ARRAY['RISK_FLAG'], 'p1', 'v1', ?)",
                UUID.randomUUID(), unknown, CLINIC_A, UUID.randomUUID(), Timestamp.from(CREATED.plusSeconds(4)));
        jdbc.update("INSERT INTO payments.payment_transactions (transaction_id, intent_id, clinic_id, charge_id, amount_cents, currency, paid_at, transaction_class, source) " +
                        "VALUES ('tx-ledger', ?, ?, 'IDC-FULL-SECRET', 2000, 'MXN', ?, 'PRIMARY', 'WEBHOOK')",
                unknown, CLINIC_A, Timestamp.from(CREATED.plusSeconds(5)));
        jdbc.update("INSERT INTO payments.payment_staff_actions (id, clinic_id, intent_id, kind, idempotency_key, request_hash, actor_user_id, " +
                        "confirmed_amount_cents, risk_acknowledged, status, outcome_code, created_at, updated_at) " +
                        "VALUES (?, ?, ?, 'RESEND_QR', 'timeline-key', ?, ?, 2000, false, 'COMPLETED', 'ENQUEUED', ?, ?)",
                UUID.randomUUID(), CLINIC_A, unknown, "b".repeat(64), UUID.randomUUID(),
                Timestamp.from(CREATED.plusSeconds(6)), Timestamp.from(CREATED.plusSeconds(7)));
        jdbc.update("INSERT INTO payments.payment_staff_actions (id, clinic_id, intent_id, kind, idempotency_key, request_hash, actor_user_id, " +
                        "risk_acknowledged, status, created_at, updated_at) VALUES (?, ?, ?, 'RESEND_QR', 'timeline-pending', ?, ?, false, 'REQUESTED', ?, ?)",
                UUID.randomUUID(), CLINIC_A, unknown, "c".repeat(64), UUID.randomUUID(),
                Timestamp.from(CREATED.plusSeconds(8)), Timestamp.from(CREATED.plusSeconds(8)));

        var summary = reader.summary(CLINIC_A);
        assertEquals(1, summary.readyJobs());
        assertEquals(1, summary.inFlightJobs());
        assertEquals(1, summary.openCases());
        assertTrue(summary.oldestReadyAge().toSeconds() >= 0);

        var detail = reader.detail(CLINIC_A, unknown).orElseThrow();
        var sources = detail.timeline().stream().map(e -> e.source()).collect(java.util.stream.Collectors.toSet());
        assertTrue(sources.containsAll(Set.of("STATUS", "JOB", "PEY_CALL", "RECEIPT", "WEBHOOK", "FRAUD", "CASE", "LEDGER", "ACTION")), sources.toString());
        assertTrue(detail.timeline().stream().anyMatch(e -> e.source().equals("ACTION") && e.code().equals("ENQUEUED")));
        assertTrue(detail.timeline().stream().anyMatch(e -> e.source().equals("ACTION") && e.detail().equals("Solicitud registrada.")));
        String rendered = detail.toString() + detail.timeline();
        for (String forbidden : List.of("qrString-secret", "raw_body-secret", "IDC-FULL-SECRET", "5512345678", "test@example.com")) {
            assertFalse(rendered.contains(forbidden), forbidden);
        }
        assertEquals("••••0002", detail.maskedChargeRef());
    }

    private void seed(UUID id, UUID clinic, String status, UUID patient, long cents, String secret) {
        jdbc.update("INSERT INTO payments.payment_intents (id, clinic_id, doctor_staff_id, appointment_request_id, " +
                        "hold_id, patient_id, patient_hmac, channel, status, amount_cents, attempt_number, max_reissues, pey_charge_id, " +
                        "qr_payload, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, 'QR', ?, ?, 1, 0, ?, ?, ?, ?)",
                id, clinic, UUID.randomUUID(), requestId(id), UUID.randomUUID(), patient, "a".repeat(64), status,
                cents, "CHARGE-SECRET-" + id.toString().substring(id.toString().length() - 4), secret,
                Timestamp.from(CREATED), Timestamp.from(CREATED));
    }

    private static UUID requestId(UUID id) {
        return id.equals(UUID.fromString("10000000-0000-0000-0000-000000000002"))
                ? UUID.fromString("40000000-0000-0000-0000-000000000002") : UUID.randomUUID();
    }

    private void insertJob(UUID intentId, UUID clinic, String state) {
        boolean leased = "LEASED".equals(state);
        jdbc.update("INSERT INTO payments.payment_issuance_jobs (intent_id, kind, command_id, clinic_id, request_id, hold_id, " +
                        "doctor_staff_id, attempt_number, amount_cents, command_valid_until, acceptance_deadline, channel, max_reissues, " +
                        "patient_hmac, patient_hmac_kid, state, lease_owner, lease_until) VALUES (?, 'TEST', ?, ?, ?, ?, ?, 1, 2000, ?, ?, 'QR', 0, ?, 'k1', ?, ?, ?)",
                intentId, UUID.randomUUID(), clinic, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                Timestamp.from(CREATED.plusSeconds(900)), Timestamp.from(CREATED.plusSeconds(800)), "a".repeat(64), state,
                leased ? "worker-test" : null, leased ? Timestamp.from(CREATED.plusSeconds(60)) : null);
    }
}
