package com.jclinical.payments.infra.jobs;

import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import com.jclinical.payments.domain.jobs.JobIntent;
import com.jclinical.payments.domain.jobs.MissedPayment;
import com.jclinical.payments.domain.jobs.PaymentJobsStore;
import com.jclinical.payments.domain.jobs.StatusStat;
import com.jclinical.payments.domain.pey.PeyChargeMode;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * {@link PaymentJobsStore} sobre {@code payments.payment_intents} y {@code payments.pey_webhook_inbox}. Las lecturas
 * de candidatos no bloquean; toda transicion es un {@code UPDATE … WHERE status = :esperado} cuyo conteo de filas decide
 * quien produce efectos (I3), asi que varias instancias pueden correr los jobs a la vez. Los instantes viajan como
 * {@code TIMESTAMPTZ} (UTC). No registra el {@code chargeId} ni el contenido de la bandeja.
 *
 * <p><b>Reloj:</b> {@code updated_at} lo fija la base ({@code now()}) en cada CAS; los plazos se comparan contra el reloj de
 * la aplicacion, asi que un desfase entre ambos mueve los plazos en esa magnitud (despreciable frente a minutos).
 */
public class JdbcPaymentJobsStore implements PaymentJobsStore {

    private static final String COLUMNS = """
            i.id, i.clinic_id, i.appointment_request_id, i.attempt_number, i.status, i.channel, i.pey_charge_id,
            i.expires_at, CASE WHEN i.status='ISSUING' THEN COALESCE(j.call_started_at,i.updated_at) ELSE i.updated_at END AS updated_at
            """;

    private static final String FIND_STALE = "SELECT " + COLUMNS + """
              FROM payments.payment_intents i
              LEFT JOIN payments.payment_issuance_jobs j ON j.intent_id=i.id
             WHERE i.status = ?
               AND (CASE WHEN i.status='ISSUING' THEN COALESCE(j.call_started_at,i.updated_at) ELSE i.updated_at END) < ?
               AND (i.status <> 'ASSESSING' OR j.intent_id IS NULL OR j.state <> 'LEASED' OR j.lease_until <= now())
               AND (i.status <> 'ISSUING' OR j.intent_id IS NULL OR j.state = 'CALL_STARTED')
               AND (j.intent_id IS NULL OR j.state <> 'CALL_STARTED' OR j.lease_until IS NULL OR j.lease_until <= now())
             ORDER BY CASE WHEN i.status='ISSUING' THEN COALESCE(j.call_started_at,i.updated_at) ELSE i.updated_at END, i.id
             LIMIT ?
            """;

    private static final String FIND_ISSUED_EXPIRED = "SELECT " + COLUMNS + """
              FROM payments.payment_intents i
              LEFT JOIN payments.payment_issuance_jobs j ON j.intent_id=i.id
             WHERE i.status = 'ISSUED' AND i.expires_at < ?
             ORDER BY i.expires_at, i.id
             LIMIT ?
            """;

    private static final String TRANSITION = """
            UPDATE payments.payment_intents
               SET status = ?, failure_reason = ?, updated_at = now(), version = version + 1
             WHERE id = ? AND status = ?
            """;

    /**
     * Bloquea el cierre si hay una fila RECEIVED/FAILED del cobro o del intent, o una UNPARSEABLE cuyo cuerpo menciona el
     * cobro o el intent. {@code strpos} compara el texto literal (sin comodines de LIKE). Solo cuentan las filas sin clinica
     * (historicas o de la ruta global) o de la clinica del intent: un aviso rechazado de otra clinica no aplaza el cierre.
     */
    private static final String UNRESOLVED_INBOX = """
            SELECT EXISTS (
                SELECT 1 FROM payments.pey_webhook_inbox w
                 WHERE w.status IN ('RECEIVED', 'FAILED')
                   AND ((?::text IS NOT NULL AND w.charge_id = ?) OR w.intent_ref = ?)
                   AND (w.clinic_id IS NULL OR w.clinic_id = (SELECT clinic_id FROM payments.payment_intents WHERE id = ?))
                UNION ALL
                SELECT 1 FROM payments.pey_webhook_inbox w
                 WHERE w.status = 'UNPARSEABLE'
                   AND ((?::text IS NOT NULL AND strpos(w.raw_body, ?) > 0) OR strpos(w.raw_body, ?) > 0)
                   AND (w.clinic_id IS NULL OR w.clinic_id = (SELECT clinic_id FROM payments.payment_intents WHERE id = ?))
            )
            """;

    /**
     * Fila sintetica RECEIVED para que B8 la procese como si hubiera llegado por webhook. {@code webhook_id}
     * determinista: dos instancias insertan una sola fila. No se inserta si la transaccion ya esta en la bandeja (el
     * indice unico por transaccion convertiria el intento en una fila DUPLICATE inutil).
     */
    private static final String RECORD_MISSED = """
            INSERT INTO payments.pey_webhook_inbox (webhook_id, webhook_timestamp, event_type, transaction_id, charge_id,
                paid_amount_cents, raw_body, status, received_at, intent_ref, paid_at)
            SELECT ?, ?, ?, ?, ?, ?, '{"source":"B12_RECONCILE"}', 'RECEIVED', ?, ?, ?
             WHERE NOT EXISTS (SELECT 1 FROM payments.pey_webhook_inbox
                                WHERE transaction_id = ? AND event_type = ? AND status <> 'DUPLICATE')
            ON CONFLICT DO NOTHING
            """;

    private static final String STATS = """
            SELECT status, count(*) AS total, min(updated_at) AS oldest
              FROM payments.payment_intents
             GROUP BY status
            """;

    private final JdbcTemplate jdbc;

    public JdbcPaymentJobsStore(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Override
    public List<JobIntent> findStale(PaymentIntentStatus status, Instant updatedBefore, int limit) {
        return jdbc.query(FIND_STALE, (rs, row) -> map(rs), status.name(), Timestamp.from(updatedBefore), limit);
    }

    @Override
    public List<JobIntent> findIssuedExpiredBefore(Instant expiresBefore, int limit) {
        return jdbc.query(FIND_ISSUED_EXPIRED, (rs, row) -> map(rs), Timestamp.from(expiresBefore), limit);
    }

    @Override
    public boolean transition(UUID intentId, PaymentIntentStatus expected, PaymentIntentStatus next, String reason) {
        return jdbc.update(TRANSITION, next.name(), reason, intentId, expected.name()) == 1;
    }

    @Override
    public boolean closeOrphan(UUID intentId, PaymentIntentStatus expected, PaymentIntentStatus next, String reason,
                               Instant staleBefore, Instant now) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                WITH locked_job AS MATERIALIZED (
                    SELECT intent_id,state,lease_until,call_started_at FROM payments.payment_issuance_jobs
                     WHERE intent_id=? FOR UPDATE
                ), eligible AS MATERIALIZED (
                    SELECT i.id FROM payments.payment_intents i LEFT JOIN locked_job j ON j.intent_id=i.id
                     WHERE i.id=? AND i.status=?
                       AND (j.intent_id IS NULL OR NOT (j.state IN ('LEASED','CALL_STARTED') AND j.lease_until>?))
                       AND (j.intent_id IS NULL OR (i.status='ASSESSING' AND j.state IN ('READY','LEASED'))
                            OR (i.status='ISSUING' AND j.state='CALL_STARTED' AND j.call_started_at<?))
                       AND (j.intent_id IS NOT NULL OR i.updated_at<?)
                ), changed_intent AS (
                    UPDATE payments.payment_intents i SET status=?, failure_reason=?, updated_at=?, version=version+1
                     FROM eligible e WHERE i.id=e.id AND i.status=? RETURNING i.id
                ), changed_job AS (
                    UPDATE payments.payment_issuance_jobs j
                       SET state=CASE WHEN ?='UNKNOWN' THEN 'NEEDS_REVIEW' ELSE 'DONE' END,
                           lease_owner=NULL,lease_until=NULL,safe_error_code=?,updated_at=?
                      FROM changed_intent c WHERE j.intent_id=c.id RETURNING j.intent_id
                ) SELECT EXISTS(SELECT 1 FROM changed_intent)
                """, Boolean.class, intentId, intentId, expected.name(), Timestamp.from(now), Timestamp.from(staleBefore),
                Timestamp.from(staleBefore), next.name(), reason, Timestamp.from(now), expected.name(), next.name(), reason,
                Timestamp.from(now)));
    }

    @Override
    public boolean hasUnresolvedInbox(UUID intentId, String chargeId) {
        String intent = intentId.toString();
        Boolean blocked = jdbc.queryForObject(UNRESOLVED_INBOX, Boolean.class,
                chargeId, chargeId, intentId, intentId, chargeId, chargeId == null ? "" : chargeId, intent, intentId);
        return Boolean.TRUE.equals(blocked);
    }

    @Override
    public boolean recordMissedPayment(MissedPayment payment) {
        Timestamp received = Timestamp.from(payment.receivedAt());
        return jdbc.update(RECORD_MISSED, "b12-reconcile-" + payment.transactionId(), received, payment.eventType(),
                payment.transactionId(), payment.chargeId(), payment.amountCents(), received, payment.intentId(),
                Timestamp.from(payment.paidAt()), payment.transactionId(), payment.eventType()) == 1;
    }

    @Override
    public Map<PaymentIntentStatus, StatusStat> statusStats() {
        Map<PaymentIntentStatus, StatusStat> stats = new EnumMap<>(PaymentIntentStatus.class);
        jdbc.query(STATS, rs -> {
            Timestamp oldest = rs.getTimestamp("oldest");
            stats.put(PaymentIntentStatus.fromDatabase(rs.getString("status")),
                    new StatusStat(rs.getLong("total"), oldest == null ? null : oldest.toInstant()));
        });
        return stats;
    }

    private static JobIntent map(ResultSet rs) throws SQLException {
        Timestamp expires = rs.getTimestamp("expires_at");
        return new JobIntent(rs.getObject("id", UUID.class), rs.getObject("clinic_id", UUID.class),
                rs.getObject("appointment_request_id", UUID.class), rs.getInt("attempt_number"),
                PaymentIntentStatus.fromDatabase(rs.getString("status")), PeyChargeMode.valueOf(rs.getString("channel")),
                rs.getString("pey_charge_id"), expires == null ? null : expires.toInstant(),
                rs.getTimestamp("updated_at").toInstant());
    }
}
