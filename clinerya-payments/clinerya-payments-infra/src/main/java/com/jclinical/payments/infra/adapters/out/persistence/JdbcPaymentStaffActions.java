package com.jclinical.payments.infra.adapters.out.persistence;

import com.jclinical.payments.domain.digital.PaymentStaffAction;
import com.jclinical.payments.domain.digital.PaymentStaffActionStore;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Adaptador JDBC de la bitacora de acciones; nunca incluye datos del QR. */
public final class JdbcPaymentStaffActions implements PaymentStaffActionStore {
    private static final String COLUMNS = "id, clinic_id, intent_id, kind, idempotency_key, request_hash, actor_user_id, " +
            "note, confirmed_amount_cents, risk_acknowledged, status, outcome_code, created_at, updated_at";
    private final JdbcTemplate jdbc;

    public JdbcPaymentStaffActions(JdbcTemplate jdbc) { this.jdbc = Objects.requireNonNull(jdbc); }

    @Override public Optional<PaymentStaffAction> findByIdempotencyKey(UUID clinicId, String key) {
        return jdbc.query("SELECT " + COLUMNS + " FROM payments.payment_staff_actions WHERE clinic_id=? AND idempotency_key=?",
                (rs, row) -> map(rs), clinicId, key).stream().findFirst();
    }

    @Override public Optional<PaymentStaffAction> findById(UUID clinicId, UUID actionId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM payments.payment_staff_actions WHERE clinic_id=? AND id=?",
                (rs, row) -> map(rs), clinicId, actionId).stream().findFirst();
    }

    @Override public InsertResult insertRequested(PaymentStaffAction action) {
        String sql = "INSERT INTO payments.payment_staff_actions (" + COLUMNS + ") VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?) " +
                "ON CONFLICT (clinic_id, idempotency_key) DO NOTHING";
        try {
            int inserted = jdbc.update(sql, action.id(), action.clinicId(), action.intentId(), action.kind().name(),
                    action.idempotencyKey(), action.requestHash(), action.actorUserId(), action.note(),
                    action.confirmedAmountCents(), action.riskAcknowledged(), action.status().name(), action.outcomeCode(),
                    Timestamp.from(action.createdAt()), Timestamp.from(action.updatedAt()));
            if (inserted == 1) return new InsertResult(action, true);
        } catch (DuplicateKeyException conflict) {
            if (!hasConstraint(conflict, "ux_payment_staff_actions_active_reissue")) throw conflict;
            throw new ActionInProgressException("Ya hay una acción de reemisión en curso para el intento.");
        }
        return new InsertResult(findByIdempotencyKey(action.clinicId(), action.idempotencyKey())
                .orElseThrow(() -> new IllegalStateException("No se pudo recuperar la acción idempotente.")), false);
    }

    @Override public int countByIntentSince(UUID clinicId, UUID intentId, PaymentStaffAction.Kind kind, Instant since) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM payments.payment_staff_actions " +
                "WHERE clinic_id=? AND intent_id=? AND kind=? AND created_at>=?", Integer.class,
                clinicId, intentId, kind.name(), Timestamp.from(since));
        return count == null ? 0 : count;
    }

    @Override public int countByClinicSince(UUID clinicId, PaymentStaffAction.Kind kind, Instant since) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM payments.payment_staff_actions " +
                "WHERE clinic_id=? AND kind=? AND created_at>=?", Integer.class,
                clinicId, kind.name(), Timestamp.from(since));
        return count == null ? 0 : count;
    }

    @Override public Optional<Instant> lastRequestedAt(UUID clinicId, UUID intentId, PaymentStaffAction.Kind kind) {
        return jdbc.query("SELECT max(created_at) AS last_at FROM payments.payment_staff_actions " +
                        "WHERE clinic_id=? AND intent_id=? AND kind=?", rs -> {
                    if (!rs.next()) return Optional.empty();
                    Timestamp stamp = rs.getTimestamp("last_at");
                    return Optional.ofNullable(stamp == null ? null : stamp.toInstant());
                }, clinicId, intentId, kind.name());
    }

    @Override public boolean markProcessed(UUID clinicId, UUID actionId, PaymentStaffAction.Status status,
                                           String outcomeCode, Instant at) {
        if (status == PaymentStaffAction.Status.REQUESTED) throw new IllegalArgumentException("El estado final es obligatorio.");
        return jdbc.update("UPDATE payments.payment_staff_actions SET status=?, outcome_code=?, updated_at=? " +
                        "WHERE clinic_id=? AND id=? AND status='REQUESTED'", status.name(), outcomeCode,
                Timestamp.from(at), clinicId, actionId) == 1;
    }

    private static PaymentStaffAction map(ResultSet rs) throws SQLException {
        Timestamp created = rs.getTimestamp("created_at");
        Timestamp updated = rs.getTimestamp("updated_at");
        return new PaymentStaffAction(rs.getObject("id", UUID.class), rs.getObject("clinic_id", UUID.class),
                rs.getObject("intent_id", UUID.class), PaymentStaffAction.Kind.valueOf(rs.getString("kind")),
                rs.getString("idempotency_key"), rs.getString("request_hash"), rs.getObject("actor_user_id", UUID.class),
                rs.getString("note"), rs.getObject("confirmed_amount_cents", Long.class), rs.getBoolean("risk_acknowledged"),
                PaymentStaffAction.Status.valueOf(rs.getString("status")), rs.getString("outcome_code"),
                created.toInstant(), updated.toInstant());
    }

    private static boolean hasConstraint(Throwable error, String constraint) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause.getMessage() != null && cause.getMessage().contains(constraint)) return true;
        }
        return false;
    }
}
