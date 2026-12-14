package com.jclinical.payments.infra.adapters.out.persistence;

import com.jclinical.payments.domain.issuance.IssuanceKind;
import com.jclinical.payments.domain.issuance.async.InsertJobResult;
import com.jclinical.payments.domain.issuance.async.IssuanceJob;
import com.jclinical.payments.domain.issuance.async.IssuanceJobState;
import com.jclinical.payments.domain.issuance.async.IssuanceJobStore;
import com.jclinical.payments.domain.issuance.async.LeasedJob;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** JDBC CAS de trabajos H3. Los cupos se reservan bajo advisory lock transaccional; QR y PII nunca se registran. */
public class JdbcIssuanceJobStore implements IssuanceJobStore {
    private static final String COLUMNS = "intent_id, kind, command_id, clinic_id, request_id, hold_id, doctor_staff_id, "
            + "attempt_number, amount_cents, command_valid_until, acceptance_deadline, channel, max_reissues, "
            + "patient_hmac, patient_hmac_kid, created_at";

    private final JdbcTemplate jdbc;

    public JdbcIssuanceJobStore(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Override
    public InsertJobResult insertIfCapacity(IssuanceJob job, int globalQueueCap, int clinicQueueCap) {
        return jdbc.queryForObject("""
                WITH lock AS MATERIALIZED (SELECT pg_advisory_xact_lock(7162041, 1)), counts AS MATERIALIZED (
                  SELECT (SELECT count(*) FROM payments.payment_issuance_jobs, lock
                           WHERE state IN ('READY','LEASED','CALL_STARTED')) AS global_count,
                         (SELECT count(*) FROM payments.payment_issuance_jobs, lock
                           WHERE clinic_id=? AND state IN ('READY','LEASED','CALL_STARTED')) AS clinic_count,
                         EXISTS (SELECT 1 FROM payments.payment_issuance_jobs, lock WHERE intent_id=?) AS duplicate
                ), inserted AS (
                  INSERT INTO payments.payment_issuance_jobs (
                    intent_id,kind,command_id,clinic_id,request_id,hold_id,doctor_staff_id,attempt_number,amount_cents,
                    command_valid_until,acceptance_deadline,channel,max_reissues,patient_hmac,patient_hmac_kid,created_at)
                  SELECT ?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,? FROM counts
                   WHERE NOT duplicate AND global_count < ? AND clinic_count < ?
                  ON CONFLICT (intent_id) DO NOTHING RETURNING intent_id
                )
                SELECT CASE WHEN duplicate THEN 'ALREADY_EXISTS'
                            WHEN EXISTS (SELECT 1 FROM inserted) THEN 'CREATED'
                            WHEN global_count >= ? THEN 'GLOBAL_CAPACITY_FULL'
                            ELSE 'CLINIC_CAPACITY_FULL' END
                  FROM counts
                """, (rs, row) -> InsertJobResult.valueOf(rs.getString(1)), job.clinicId(), job.intentId(),
                job.intentId(), job.kind().name(), job.commandId(), job.clinicId(), job.requestId(), job.holdId(),
                job.doctorStaffId(), job.attemptNumber(), job.amountCents(), Timestamp.from(job.commandValidUntil()),
                Timestamp.from(job.acceptanceDeadline()), job.channel(), job.maxReissues(), job.patientHmac(),
                job.patientHmacKid(), Timestamp.from(job.createdAt()), globalQueueCap, clinicQueueCap, globalQueueCap);
    }

    @Override public Optional<IssuanceJob> find(UUID intentId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM payments.payment_issuance_jobs WHERE intent_id=?",
                JdbcIssuanceJobStore::mapJob, intentId).stream().findFirst();
    }

    @Override public Optional<IssuanceJobState> stateOf(UUID intentId) {
        return jdbc.query("SELECT state FROM payments.payment_issuance_jobs WHERE intent_id=?",
                (rs, row) -> IssuanceJobState.valueOf(rs.getString(1)), intentId).stream().findFirst();
    }

    @Override
    public Optional<LeasedJob> claimNext(String owner, Instant now, Duration lease, int globalCap, int clinicCap) {
        return jdbc.query("""
                WITH lock AS (SELECT pg_advisory_xact_lock(7162041, 1)), candidate AS (
                  SELECT j.intent_id FROM payments.payment_issuance_jobs j, lock
                   WHERE j.state='READY' AND j.available_at <= ?
                     AND (SELECT count(*) FROM payments.payment_issuance_jobs x WHERE x.state IN ('LEASED','CALL_STARTED')) < ?
                     AND (SELECT count(*) FROM payments.payment_issuance_jobs x WHERE x.clinic_id=j.clinic_id AND x.state IN ('LEASED','CALL_STARTED')) < ?
                   ORDER BY j.created_at, j.intent_id FOR UPDATE OF j SKIP LOCKED LIMIT 1
                )
                UPDATE payments.payment_issuance_jobs j
                   SET state='LEASED', lease_owner=?, lease_until=?, lease_generation=lease_generation+1,
                       attempts=attempts+1, updated_at=?
                  FROM candidate c WHERE j.intent_id=c.intent_id
                RETURNING j.*
                """, (rs, row) -> {
            long generation = rs.getLong("lease_generation");
            Instant until = rs.getTimestamp("lease_until").toInstant();
            IssuanceJob job = mapJob(rs, row);
            return new LeasedJob(job, owner, generation, until);
        }, Timestamp.from(now), globalCap, clinicCap, owner, Timestamp.from(now.plus(lease)), Timestamp.from(now))
                .stream().findFirst();
    }

    @Override public boolean heartbeat(UUID id, String owner, long generation, Instant until) {
        return jdbc.update("UPDATE payments.payment_issuance_jobs SET lease_until=?, updated_at=now() WHERE intent_id=? "
                + "AND state='LEASED' AND lease_owner=? AND lease_generation=? AND lease_until>now()",
                Timestamp.from(until), id, owner, generation) == 1;
    }

    @Override public boolean markCallStarted(UUID id, String owner, long generation, Instant started, Instant now) {
        return jdbc.update("UPDATE payments.payment_issuance_jobs SET state='CALL_STARTED', call_started_at=?, "
                + "updated_at=? WHERE intent_id=? AND state='LEASED' "
                + "AND lease_owner=? AND lease_generation=? AND lease_until>?", Timestamp.from(started), Timestamp.from(now),
                id, owner, generation, Timestamp.from(now)) == 1;
    }

    @Override public boolean recordBounds(UUID id, String owner, long generation, Instant hold, Instant qr) {
        return jdbc.update("UPDATE payments.payment_issuance_jobs SET renewed_hold_expires_at=?, qr_expires_at=?, updated_at=now() "
                + "WHERE intent_id=? AND state='LEASED' AND lease_owner=? AND lease_generation=? AND lease_until>now()",
                Timestamp.from(hold), Timestamp.from(qr), id, owner, generation) == 1;
    }

    @Override public boolean releaseToReady(UUID id, String owner, long generation, Instant available, String code) {
        return jdbc.update("UPDATE payments.payment_issuance_jobs SET state='READY', available_at=?, lease_owner=NULL, "
                + "lease_until=NULL, safe_error_code=?, updated_at=now() WHERE intent_id=? AND state='LEASED' "
                + "AND lease_owner=? AND lease_generation=? AND lease_until>now()", Timestamp.from(available), code,
                id, owner, generation) == 1;
    }

    @Override public boolean complete(UUID id, String owner, long generation) {
        return jdbc.update("UPDATE payments.payment_issuance_jobs SET state='DONE', lease_owner=NULL, lease_until=NULL, "
                + "updated_at=now() WHERE intent_id=? AND state IN ('LEASED','CALL_STARTED') AND lease_owner IS NOT DISTINCT FROM ? "
                + "AND lease_generation=? AND lease_until>now()", id, owner, generation) == 1;
    }

    @Override public boolean markNeedsReview(UUID id, String code) {
        return jdbc.update("UPDATE payments.payment_issuance_jobs SET state='NEEDS_REVIEW', lease_owner=NULL, lease_until=NULL, "
                + "safe_error_code=?, updated_at=now() WHERE intent_id=? AND state IN ('READY','LEASED','CALL_STARTED')",
                code, id) == 1;
    }

    @Override public boolean closeOrphan(UUID id, Instant now) {
        return jdbc.update("UPDATE payments.payment_issuance_jobs SET state='NEEDS_REVIEW', lease_owner=NULL, lease_until=NULL, "
                + "safe_error_code='ISSUING_ORPHANED', updated_at=? WHERE intent_id=? AND state='CALL_STARTED' "
                + "AND lease_until IS NOT NULL AND lease_until<=?", Timestamp.from(now), id, Timestamp.from(now)) == 1;
    }

    @Override public int recoverExpiredLeases(Instant now) {
        return jdbc.update("UPDATE payments.payment_issuance_jobs SET state='READY', available_at=?, lease_owner=NULL, "
                + "lease_until=NULL, lease_generation=lease_generation+1, updated_at=? WHERE state='LEASED' AND lease_until<=?",
                Timestamp.from(now), Timestamp.from(now), Timestamp.from(now));
    }

    @Override public List<UUID> findExpiredBeforeStart(Instant now, int limit) {
        return jdbc.query("SELECT intent_id FROM payments.payment_issuance_jobs WHERE state='READY' "
                + "AND acceptance_deadline<=? ORDER BY acceptance_deadline,intent_id LIMIT ?",
                (rs, row) -> rs.getObject(1, UUID.class), Timestamp.from(now), limit);
    }

    @Override public boolean closeExpiredBeforeStart(UUID intentId, Instant now) {
        return jdbc.update("UPDATE payments.payment_issuance_jobs SET state='DONE', safe_error_code='ACCEPTANCE_DEADLINE_EXPIRED', "
                + "updated_at=? WHERE intent_id=? AND state='READY' AND acceptance_deadline<=?",
                Timestamp.from(now), intentId, Timestamp.from(now)) == 1;
    }

    @Override public JobQueueStats stats(Instant now) {
        return jdbc.queryForObject("""
                SELECT count(*) FILTER (WHERE state='READY') AS ready,
                       count(*) FILTER (WHERE state IN ('LEASED','CALL_STARTED')) AS inflight,
                       min(created_at) FILTER (WHERE state='READY') AS oldest
                  FROM payments.payment_issuance_jobs
                """, (rs, row) -> {
            Timestamp oldest = rs.getTimestamp("oldest");
            return new JobQueueStats(rs.getInt("ready"), rs.getInt("inflight"),
                    oldest == null ? Duration.ZERO : Duration.between(oldest.toInstant(), now));
        });
    }

    private static IssuanceJob mapJob(ResultSet rs, int row) throws SQLException {
        return new IssuanceJob(rs.getObject("intent_id", UUID.class), IssuanceKind.valueOf(rs.getString("kind")),
                rs.getObject("command_id", UUID.class), rs.getObject("clinic_id", UUID.class),
                rs.getObject("request_id", UUID.class), rs.getObject("hold_id", UUID.class),
                rs.getObject("doctor_staff_id", UUID.class), rs.getInt("attempt_number"), rs.getLong("amount_cents"),
                rs.getTimestamp("command_valid_until").toInstant(), rs.getTimestamp("acceptance_deadline").toInstant(),
                rs.getString("channel"), rs.getInt("max_reissues"), rs.getString("patient_hmac"),
                rs.getString("patient_hmac_kid"), rs.getTimestamp("created_at").toInstant());
    }
}
