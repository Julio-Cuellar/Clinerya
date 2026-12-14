package com.jclinical.payments.infra.adapters.out.persistence;

import com.jclinical.payments.domain.digital.*;
import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import com.jclinical.payments.infra.pey.PeyErrorRedactor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/** JDBC de solo lectura para Pagos digitales; toda lectura se limita a una clínica. */
public final class JdbcDigitalPaymentsReader implements DigitalPaymentsReadPort {
    private final JdbcTemplate jdbc;

    public JdbcDigitalPaymentsReader(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc);
    }

    @Override
    public DigitalPaymentsPage list(UUID clinicId, DigitalPaymentsFilter filter) {
        Objects.requireNonNull(clinicId);
        Objects.requireNonNull(filter);
        Query query = listQuery(clinicId, filter);
        Long total = jdbc.queryForObject("SELECT count(*) FROM payments.payment_intents i " + query.where(), Long.class,
                query.args().toArray());
        List<Object> pageArgs = new ArrayList<>(query.args());
        pageArgs.add(filter.size());
        pageArgs.add((long) filter.page() * filter.size());
        List<DigitalPaymentRow> rows = jdbc.query("""
                SELECT i.id, i.appointment_request_id, i.patient_id, i.status, i.attempt_number, i.amount_cents,
                       i.channel, i.failure_reason,
                       (SELECT e.cause_code FROM payments.pey_call_evidence e
                         WHERE e.intent_id=i.id ORDER BY e.started_at DESC, e.id DESC LIMIT 1) AS cause_code,
                       (SELECT e.http_status FROM payments.pey_call_evidence e
                         WHERE e.intent_id=i.id ORDER BY e.started_at DESC, e.id DESC LIMIT 1) AS http_status,
                       j.state AS job_state, i.created_at, i.updated_at, i.expires_at
                  FROM payments.payment_intents i
                  LEFT JOIN payments.payment_issuance_jobs j ON j.intent_id=i.id AND j.clinic_id=i.clinic_id
                """ + query.where() + " ORDER BY i.created_at DESC, i.id LIMIT ? OFFSET ?",
                (rs, n) -> row(rs.getObject("id", UUID.class), rs.getObject("appointment_request_id", UUID.class),
                        rs.getObject("patient_id", UUID.class), rs.getString("status"), rs.getInt("attempt_number"),
                        rs.getLong("amount_cents"), rs.getString("channel"), rs.getString("failure_reason"),
                        rs.getString("cause_code"), (Integer) rs.getObject("http_status"), rs.getString("job_state"),
                        rs.getTimestamp("created_at"), rs.getTimestamp("updated_at"), rs.getTimestamp("expires_at")),
                pageArgs.toArray());
        return new DigitalPaymentsPage(rows, total == null ? 0 : total, filter.page(), filter.size());
    }

    @Override
    public DigitalPaymentsSummary summary(UUID clinicId) {
        Objects.requireNonNull(clinicId);
        Map<PaymentIntentStatus, Long> statuses = new EnumMap<>(PaymentIntentStatus.class);
        jdbc.query("SELECT status, count(*) AS total FROM payments.payment_intents WHERE clinic_id=? GROUP BY status",
                (RowCallbackHandler) rs -> statuses.put(PaymentIntentStatus.fromDatabase(rs.getString("status")), rs.getLong("total")), clinicId);
        long ready = count("SELECT count(*) FROM payments.payment_issuance_jobs WHERE clinic_id=? AND state='READY'", clinicId);
        long inFlight = count("SELECT count(*) FROM payments.payment_issuance_jobs WHERE clinic_id=? AND state IN ('LEASED','CALL_STARTED')", clinicId);
        Long openCases = jdbc.queryForObject("SELECT count(*) FROM payments.payment_review_cases WHERE clinic_id=? AND status='OPEN'",
                Long.class, clinicId);
        Timestamp oldest = jdbc.query("SELECT min(created_at) AS oldest FROM payments.payment_issuance_jobs WHERE clinic_id=? AND state='READY'",
                rs -> rs.next() ? rs.getTimestamp("oldest") : null, clinicId);
        Duration age = oldest == null ? Duration.ZERO : Duration.between(oldest.toInstant(), Instant.now()).isNegative()
                ? Duration.ZERO : Duration.between(oldest.toInstant(), Instant.now());
        return new DigitalPaymentsSummary(statuses, ready, inFlight, age, openCases == null ? 0 : openCases);
    }

    @Override
    public Optional<DigitalPaymentDetailData> detail(UUID clinicId, UUID intentId) {
        Objects.requireNonNull(clinicId);
        Objects.requireNonNull(intentId);
        List<DetailSeed> found = jdbc.query("""
                SELECT i.id, i.appointment_request_id, i.patient_id, i.status, i.attempt_number, i.amount_cents,
                       i.channel, i.failure_reason,
                       (SELECT e.cause_code FROM payments.pey_call_evidence e WHERE e.intent_id=i.id ORDER BY e.started_at DESC, e.id DESC LIMIT 1) AS cause_code,
                       (SELECT e.http_status FROM payments.pey_call_evidence e WHERE e.intent_id=i.id ORDER BY e.started_at DESC, e.id DESC LIMIT 1) AS http_status,
                       j.state AS job_state, i.created_at, i.updated_at, i.expires_at,
                       CASE WHEN i.pey_charge_id IS NULL THEN NULL ELSE RIGHT(i.pey_charge_id, 4) END AS charge_last4
                  FROM payments.payment_intents i
                  LEFT JOIN payments.payment_issuance_jobs j ON j.intent_id=i.id AND j.clinic_id=i.clinic_id
                 WHERE i.id=? AND i.clinic_id=?
                """, (rs, n) -> {
            DigitalPaymentRow row = row(rs.getObject("id", UUID.class), rs.getObject("appointment_request_id", UUID.class),
                    rs.getObject("patient_id", UUID.class), rs.getString("status"), rs.getInt("attempt_number"),
                    rs.getLong("amount_cents"), rs.getString("channel"), rs.getString("failure_reason"),
                    rs.getString("cause_code"), (Integer) rs.getObject("http_status"), rs.getString("job_state"),
                    rs.getTimestamp("created_at"), rs.getTimestamp("updated_at"), rs.getTimestamp("expires_at"));
            String last4 = rs.getString("charge_last4");
            return new DetailSeed(row, last4 == null ? null : "••••" + last4);
        }, intentId, clinicId);
        if (found.isEmpty()) return Optional.empty();
        // La segunda consulta aporta únicamente títulos/códigos y metadatos ya redactados, nunca cuerpos crudos.
        List<TimelineEntry> timeline = timeline(clinicId, intentId);
        return Optional.of(new DigitalPaymentDetailData(found.getFirst().row(), found.getFirst().maskedRef(), timeline));
    }

    private List<TimelineEntry> timeline(UUID clinicId, UUID intentId) {
        List<TimelineEntry> result = new ArrayList<>();
        jdbc.query("SELECT to_status, from_status, failure_reason, changed_at FROM payments.payment_intent_status_log " +
                        "WHERE intent_id=? AND clinic_id=? ORDER BY changed_at,id",
                (RowCallbackHandler) rs -> result.add(new TimelineEntry(instant(rs.getTimestamp("changed_at")), "STATUS", rs.getString("to_status"),
                        "INFO", "Cambio de estado: " + Objects.toString(rs.getString("from_status"), "nuevo") + " → " + rs.getString("to_status"),
                        Objects.toString(PeyErrorRedactor.redact(rs.getString("failure_reason")), ""))), intentId, clinicId);
        jdbc.query("SELECT state, safe_error_code, created_at, updated_at FROM payments.payment_issuance_jobs " +
                        "WHERE intent_id=? AND clinic_id=?",
                (RowCallbackHandler) rs -> result.add(new TimelineEntry(instant(rs.getTimestamp("updated_at")), "JOB", rs.getString("state"),
                        "INFO", "Trabajo de emisión: " + rs.getString("state"), Objects.toString(rs.getString("safe_error_code"), ""))), intentId, clinicId);
        jdbc.query("SELECT operation, started_at, duration_ms, http_status, outcome, cause_code, error_excerpt, response_fields, exception_type " +
                        "FROM payments.pey_call_evidence WHERE intent_id=? AND clinic_id=? ORDER BY started_at,id",
                (RowCallbackHandler) rs -> {
                    String detail = rs.getString("cause_code");
                    if (detail == null || detail.isBlank()) detail = PeyErrorRedactor.redact(rs.getString("error_excerpt"));
                    if (detail == null || detail.isBlank()) detail = rs.getString("response_fields");
                    if (detail == null || detail.isBlank()) detail = rs.getString("exception_type");
                    if (detail == null) detail = "";
                    Integer status = (Integer) rs.getObject("http_status");
                    result.add(new TimelineEntry(instant(rs.getTimestamp("started_at")), "PEY_CALL",
                            rs.getString("outcome"), status == null ? "WARN" : status >= 400 ? "ERROR" : "INFO",
                            rs.getString("operation") + (status == null ? "" : " (HTTP " + status + ")"), detail));
                }, intentId, clinicId);
        jdbc.query("SELECT received_at, RIGHT(charge_id,4) AS last4, LEFT(response_hash,8) AS hash_prefix " +
                        "FROM payments.payment_issuance_receipts r JOIN payments.payment_intents i ON i.id=r.intent_id " +
                        "WHERE r.intent_id=? AND i.clinic_id=?",
                (RowCallbackHandler) rs -> result.add(new TimelineEntry(instant(rs.getTimestamp("received_at")), "RECEIPT", "RECEIVED", "INFO",
                        "Respuesta de Pey recibida", "Referencia ••••" + rs.getString("last4") + "; hash " + rs.getString("hash_prefix"))),
                intentId, clinicId);
        jdbc.query("SELECT w.received_at, w.event_type, w.status FROM payments.pey_webhook_inbox w " +
                        "JOIN payments.payment_intents i ON i.clinic_id=w.clinic_id " +
                        "WHERE i.id=? AND w.clinic_id=? AND (w.charge_id=i.pey_charge_id OR w.transaction_id=i.pey_transaction_id)",
                (RowCallbackHandler) rs -> result.add(new TimelineEntry(instant(rs.getTimestamp("received_at")), "WEBHOOK", rs.getString("status"),
                        "INFO", "Webhook de Pey", Objects.toString(rs.getString("event_type"), "Evento recibido"))), intentId, clinicId);
        jdbc.query("SELECT evaluated_at, stage, decision, reason_codes FROM payments.fraud_reviews " +
                        "WHERE payment_intent_id=? AND clinic_id=? ORDER BY evaluated_at,id",
                (RowCallbackHandler) rs -> result.add(new TimelineEntry(instant(rs.getTimestamp("evaluated_at")), "FRAUD", rs.getString("decision"),
                        "INFO", "Evaluación antifraude", rs.getString("stage") + ": " + String.join(", ",
                                Arrays.asList((String[]) rs.getArray("reason_codes").getArray())))), intentId, clinicId);
        jdbc.query("SELECT id, case_type, status, opened_at, resolved_at FROM payments.payment_review_cases " +
                        "WHERE intent_id=? AND clinic_id=? ORDER BY opened_at,id",
                (RowCallbackHandler) rs -> result.add(new TimelineEntry(instant(rs.getTimestamp("opened_at")), "CASE", rs.getString("status"),
                        "WARN", "Caso de revisión: " + rs.getString("case_type"), rs.getString("status"))), intentId, clinicId);
        jdbc.query("SELECT l.created_at, l.action, l.from_status, l.to_status FROM payments.payment_review_case_log l " +
                        "JOIN payments.payment_review_cases c ON c.id=l.case_id " +
                        "WHERE c.intent_id=? AND c.clinic_id=? ORDER BY l.created_at,l.id",
                (RowCallbackHandler) rs -> result.add(new TimelineEntry(instant(rs.getTimestamp("created_at")), "CASE", rs.getString("action"),
                        "INFO", "Actividad del caso", Objects.toString(rs.getString("from_status"), "") + " → " +
                        Objects.toString(rs.getString("to_status"), ""))), intentId, clinicId);
        jdbc.query("SELECT kind, status, outcome_code, created_at, updated_at FROM payments.payment_staff_actions " +
                        "WHERE intent_id=? AND clinic_id=? ORDER BY created_at,id",
                (RowCallbackHandler) rs -> {
                    String kind = rs.getString("kind");
                    String status = rs.getString("status");
                    result.add(new TimelineEntry(instant(rs.getTimestamp("created_at")), "ACTION", kind, "INFO",
                            "Acción solicitada: " + kind, "Solicitud registrada."));
                    if (!"REQUESTED".equals(status)) {
                        String outcome = rs.getString("outcome_code");
                        result.add(new TimelineEntry(instant(rs.getTimestamp("updated_at")), "ACTION",
                                outcome == null ? status : outcome, "COMPLETED".equals(status) ? "INFO" : "WARN",
                                "Acción " + ("COMPLETED".equals(status) ? "completada" : "rechazada"),
                                outcome == null ? "Acción procesada." : outcome));
                    }
                }, intentId, clinicId);
        jdbc.query("SELECT paid_at, transaction_class, source FROM payments.payment_transactions WHERE intent_id=? AND clinic_id=? ORDER BY paid_at,transaction_id",
                (RowCallbackHandler) rs -> result.add(new TimelineEntry(instant(rs.getTimestamp("paid_at")), "LEDGER", rs.getString("transaction_class"),
                        "INFO", "Movimiento de pago", rs.getString("source"))), intentId, clinicId);
        result.sort(Comparator.comparing(TimelineEntry::at));
        return List.copyOf(result);
    }

    private Query listQuery(UUID clinicId, DigitalPaymentsFilter filter) {
        StringBuilder where = new StringBuilder(" WHERE i.clinic_id=?");
        List<Object> args = new ArrayList<>(); args.add(clinicId);
        if (!filter.statuses().isEmpty()) {
            where.append(" AND i.status IN (").append(String.join(",", Collections.nCopies(filter.statuses().size(), "?"))).append(')');
            filter.statuses().stream().map(Enum::name).sorted().forEach(args::add);
        }
        if (filter.from() != null) { where.append(" AND i.created_at>=?"); args.add(Timestamp.from(filter.from())); }
        if (filter.to() != null) { where.append(" AND i.created_at<?"); args.add(Timestamp.from(filter.to())); }
        if (filter.minAmountCents() != null) { where.append(" AND i.amount_cents>=?"); args.add(filter.minAmountCents()); }
        if (filter.maxAmountCents() != null) { where.append(" AND i.amount_cents<=?"); args.add(filter.maxAmountCents()); }
        if (filter.patientId() != null) { where.append(" AND i.patient_id=?"); args.add(filter.patientId()); }
        if (filter.requestId() != null) { where.append(" AND i.appointment_request_id=?"); args.add(filter.requestId()); }
        if (filter.onlyErrors()) where.append(" AND (i.status IN ('ISSUE_FAILED','UNKNOWN','REVIEW_REQUIRED','CANCELLED') OR EXISTS " +
                "(SELECT 1 FROM payments.payment_issuance_jobs j WHERE j.intent_id=i.id AND j.clinic_id=i.clinic_id AND j.state='NEEDS_REVIEW'))");
        return new Query(where.toString(), args);
    }

    private long count(String sql, UUID clinic) {
        Long value = jdbc.queryForObject(sql, Long.class, clinic);
        return value == null ? 0 : value;
    }

    private static DigitalPaymentRow row(UUID id, UUID requestId, UUID patientId, String status, int attempt, long amount,
                                         String channel, String failure, String cause, Integer http, String job,
                                         Timestamp created, Timestamp updated, Timestamp expires) {
        return new DigitalPaymentRow(id, requestId, patientId, PaymentIntentStatus.fromDatabase(status), attempt, amount,
                channel, PeyErrorRedactor.redact(failure), cause, http, job, instant(created), instant(updated), instant(expires));
    }

    private static Instant instant(Timestamp value) { return value == null ? null : value.toInstant(); }
    private record Query(String where, List<Object> args) { }
    private record DetailSeed(DigitalPaymentRow row, String maskedRef) { }
}
