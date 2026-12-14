package com.jclinical.payments.infra.adapters.out.persistence;

import com.jclinical.payments.domain.fraud.FraudAssessmentPort.PreQrReason;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort.PreQrResponse;
import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import com.jclinical.payments.domain.issuance.ConsumedCommand;
import com.jclinical.payments.domain.issuance.CreateOutcome;
import com.jclinical.payments.domain.issuance.IssuanceIntent;
import com.jclinical.payments.domain.issuance.IssuanceOutcomes;
import com.jclinical.payments.domain.issuance.IssuanceStore;
import com.jclinical.payments.domain.pey.PeyChargeMode;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * {@link IssuanceStore} sobre {@code payments.payment_intents}, {@code payments.consumed_commands} y
 * {@code payments.fraud_reviews}. Toda transicion es un {@code UPDATE … WHERE status = :esperado} cuyo conteo de
 * filas decide quien produce efectos (I3). Ninguna sentencia toma {@code FOR UPDATE}: el unico bloqueo es el que
 * el propio {@code UPDATE}/{@code INSERT} mantiene hasta el commit de la transaccion corta de quien llama (§6.1).
 * No registra el contenido del QR ni identificadores del paciente.
 */
public class JdbcIssuanceStore implements IssuanceStore {

    private static final String CLAIM = """
            INSERT INTO payments.consumed_commands (command_id, outcome, request_id)
            VALUES (?, ?, ?)
            ON CONFLICT (command_id) DO NOTHING
            """;

    private static final String INSERT_INTENT = """
            INSERT INTO payments.payment_intents (id, clinic_id, doctor_staff_id, appointment_request_id, hold_id,
                patient_id, patient_hmac, patient_hmac_kid, channel, status, amount_cents, attempt_number,
                max_reissues, source_event_id)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT DO NOTHING
            """;

    private static final String CLASSIFY_CONFLICT = """
            SELECT
              EXISTS (SELECT 1 FROM payments.payment_intents
                       WHERE appointment_request_id = ? AND status NOT IN ('ISSUE_FAILED', 'CLOSED')) AS live,
              EXISTS (SELECT 1 FROM payments.payment_intents
                       WHERE appointment_request_id = ? AND attempt_number = ?) AS attempt_used,
              EXISTS (SELECT 1 FROM payments.payment_intents WHERE id = ?) AS id_used
            """;

    private static final String BY_SOURCE_EVENT = """
            SELECT id, clinic_id, doctor_staff_id, appointment_request_id, hold_id, attempt_number, amount_cents,
                   channel, max_reissues, patient_hmac, patient_hmac_kid, status
              FROM payments.payment_intents WHERE source_event_id = ?
            """;

    private static final String BY_ID = """
            SELECT id, clinic_id, doctor_staff_id, appointment_request_id, hold_id, attempt_number, amount_cents,
                   channel, max_reissues, patient_hmac, patient_hmac_kid, status
              FROM payments.payment_intents WHERE id = ?
            """;

    private static final String CAS = """
            UPDATE payments.payment_intents
               SET status = ?, failure_reason = COALESCE(?, failure_reason), updated_at = now(), version = version + 1
             WHERE id = ? AND status = ?
            """;

    private static final String CHARGE_AND_MOVE = """
            UPDATE payments.payment_intents
               SET status = ?, pey_charge_id = ?, expires_at = ?, qr_payload = ?, failure_reason = ?,
                   updated_at = now(), version = version + 1
             WHERE id = ? AND status = 'ISSUING'
            """;

    private static final String ISSUED_WITH_IMAGE = """
            UPDATE payments.payment_intents
               SET status = ?, pey_charge_id = ?, expires_at = ?, qr_payload = ?, qr_image = ?, failure_reason = NULL,
                   updated_at = now(), version = version + 1
             WHERE id = ? AND status = 'ISSUING'
            """;

    private static final String ATTACH_TO_UNKNOWN = """
            UPDATE payments.payment_intents
               SET pey_charge_id = ?, expires_at = ?, qr_payload = ?, updated_at = now(), version = version + 1
             WHERE id = ? AND status = 'UNKNOWN'
            """;

    private static final String ISSUED_FROM_UNKNOWN = """
            UPDATE payments.payment_intents
               SET status = 'ISSUED', pey_charge_id = ?, expires_at = ?, qr_payload = ?, qr_image = ?, failure_reason = NULL,
                   updated_at = now(), version = version + 1
             WHERE id = ? AND status = 'UNKNOWN'
            """;

    private static final String RECORD_REVIEW = """
            INSERT INTO payments.fraud_reviews (id, payment_intent_id, clinic_id, stage, request_id, decision, score,
                reason_codes, policy_version, schema_version, evaluated_at)
            VALUES (?, ?, ?, 'PRE_QR', ?, ?, ?, CAST(? AS text[]), ?, ?, ?)
            ON CONFLICT DO NOTHING
            """;

    private final JdbcTemplate jdbc;

    public JdbcIssuanceStore(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Override
    public boolean claimCommand(UUID commandId, UUID requestId) {
        return jdbc.update(CLAIM, commandId, IssuanceOutcomes.PROCESSING, requestId) == 1;
    }

    @Override
    public Optional<ConsumedCommand> findCommand(UUID commandId) {
        return jdbc.query("SELECT command_id, outcome, request_id, reason FROM payments.consumed_commands WHERE command_id = ?",
                (rs, row) -> new ConsumedCommand(rs.getObject("command_id", UUID.class), rs.getString("outcome"),
                        rs.getObject("request_id", UUID.class), rs.getString("reason")), commandId)
                .stream().findFirst();
    }

    @Override
    public void resolveCommand(UUID commandId, String outcome, String reason) {
        int rows = jdbc.update("UPDATE payments.consumed_commands SET outcome = ?, reason = ? WHERE command_id = ?",
                outcome, reason, commandId);
        if (rows != 1) {
            throw new IllegalStateException("El comando reclamado no existe: no se puede resolver");
        }
    }

    @Override
    public CreateOutcome createIntent(IssuanceIntent intent, UUID patientId, UUID sourceEventId) {
        int rows = jdbc.update(INSERT_INTENT, intent.id(), intent.clinicId(), intent.doctorStaffId(),
                intent.requestId(), intent.holdId(), patientId, intent.patientHmac(), intent.patientHmacKid(),
                intent.channel().name(), intent.status().name(), intent.amountCents(), intent.attemptNumber(), intent.maxReissues(),
                sourceEventId);
        if (rows == 1) {
            return CreateOutcome.CREATED;
        }
        // ON CONFLICT DO NOTHING no dice cual indice choco: se clasifica con lecturas simples (sin bloqueo).
        boolean[] flags = jdbc.queryForObject(CLASSIFY_CONFLICT,
                (rs, row) -> new boolean[]{rs.getBoolean("live"), rs.getBoolean("attempt_used"), rs.getBoolean("id_used")},
                intent.requestId(), intent.requestId(), intent.attemptNumber(), intent.id());
        if (flags[0]) {
            return CreateOutcome.LIVE_INTENT_EXISTS;
        }
        if (flags[1]) {
            return CreateOutcome.ATTEMPT_EXISTS;
        }
        if (flags[2]) {
            return CreateOutcome.INTENT_ID_IN_USE;
        }
        return CreateOutcome.SOURCE_EVENT_EXISTS;
    }

    @Override
    public Optional<IssuanceIntent> findBySourceEvent(UUID sourceEventId) {
        return jdbc.query(BY_SOURCE_EVENT, JdbcIssuanceStore::mapIntent, sourceEventId).stream().findFirst();
    }

    @Override
    public Optional<IssuanceIntent> findById(UUID intentId) {
        return jdbc.query(BY_ID, JdbcIssuanceStore::mapIntent, intentId).stream().findFirst();
    }

    @Override
    public boolean casStatus(UUID intentId, PaymentIntentStatus expected, PaymentIntentStatus next, String failureReason) {
        return jdbc.update(CAS, next.name(), failureReason, intentId, expected.name()) == 1;
    }

    @Override
    public boolean markIssued(UUID intentId, String chargeId, Instant expiresAt, String qrPayload, byte[] qrImagePng) {
        return jdbc.update(ISSUED_WITH_IMAGE, PaymentIntentStatus.ISSUED.name(), chargeId, Timestamp.from(expiresAt),
                qrPayload, qrImagePng, intentId) == 1;
    }

    @Override
    public boolean markCancelledWithCharge(UUID intentId, String chargeId, Instant expiresAt, String qrPayload,
                                           String reason) {
        return jdbc.update(CHARGE_AND_MOVE, PaymentIntentStatus.CANCELLED.name(), chargeId, Timestamp.from(expiresAt),
                qrPayload, reason, intentId) == 1;
    }

    @Override
    public boolean attachChargeToUnknown(UUID intentId, String chargeId, Instant expiresAt, String qrPayload) {
        return jdbc.update(ATTACH_TO_UNKNOWN, chargeId, Timestamp.from(expiresAt), qrPayload, intentId) == 1;
    }

    @Override
    public boolean markIssuedFromUnknown(UUID intentId, String chargeId, Instant expiresAt, String qrPayload,
                                         byte[] qrImagePng) {
        return jdbc.update(ISSUED_FROM_UNKNOWN, chargeId, Timestamp.from(expiresAt), qrPayload, qrImagePng, intentId) == 1;
    }

    @Override
    public void recordPreQrReview(UUID intentId, UUID clinicId, UUID requestId, PreQrResponse response) {
        jdbc.update(RECORD_REVIEW, response.assessmentId(), intentId, clinicId, requestId, response.decision().name(),
                response.score(), textArray(response.reasonCodes()), response.policyVersion(), response.schemaVersion(),
                Timestamp.from(response.evaluatedAt().toInstant()));
    }

    /** Literal de arreglo de PostgreSQL con los codigos del contrato (enumeracion cerrada: sin comillas ni comas). */
    private static String textArray(List<PreQrReason> reasons) {
        return reasons.stream().map(Enum::name).collect(Collectors.joining(",", "{", "}"));
    }

    private static IssuanceIntent mapIntent(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new IssuanceIntent(rs.getObject("id", UUID.class), rs.getObject("clinic_id", UUID.class),
                rs.getObject("doctor_staff_id", UUID.class), rs.getObject("appointment_request_id", UUID.class),
                rs.getObject("hold_id", UUID.class), rs.getInt("attempt_number"), rs.getLong("amount_cents"),
                PeyChargeMode.valueOf(rs.getString("channel")), rs.getInt("max_reissues"),
                rs.getString("patient_hmac").strip(), rs.getString("patient_hmac_kid"),
                PaymentIntentStatus.fromDatabase(rs.getString("status")));
    }
}
