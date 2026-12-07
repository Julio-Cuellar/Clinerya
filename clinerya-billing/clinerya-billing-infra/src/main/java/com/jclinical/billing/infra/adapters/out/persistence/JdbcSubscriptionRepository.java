package com.jclinical.billing.infra.adapters.out.persistence;

import com.jclinical.billing.domain.stripe.SubscriptionRecord;
import com.jclinical.billing.domain.stripe.SubscriptionRepositoryPort;
import com.jclinical.core.plan.ClinicPlanCode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

/** Persistencia JDBC de las suscripciones de Stripe de cada clínica ({@code billing.stripe_subscriptions}). */
public class JdbcSubscriptionRepository implements SubscriptionRepositoryPort {

    private static final String COLUMNS =
            "select subscription_id, clinic_id, customer_id, plan_code, extra_users, extra_storage_bytes, "
                    + "last_state_event_at, grace_until from billing.stripe_subscriptions ";

    private static final RowMapper<SubscriptionRecord> MAPPER = JdbcSubscriptionRepository::map;

    private final JdbcTemplate jdbc;

    public JdbcSubscriptionRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<SubscriptionRecord> findBySubscriptionId(String subscriptionId) {
        return jdbc.query(COLUMNS + "where subscription_id = ?", MAPPER, subscriptionId).stream().findFirst();
    }

    @Override
    public Optional<SubscriptionRecord> findByClinicId(UUID clinicId) {
        return jdbc.query(COLUMNS + "where clinic_id = ? order by updated_at desc", MAPPER, clinicId).stream().findFirst();
    }

    @Override
    public List<SubscriptionRecord> findGraceExpiredBy(Instant now) {
        return jdbc.query(COLUMNS + "where grace_until is not null and grace_until <= ? order by grace_until",
                MAPPER, Timestamp.from(now));
    }

    @Override
    public List<SubscriptionRecord> findAll() {
        return jdbc.query(COLUMNS + "order by updated_at", MAPPER);
    }

    @Override
    public void save(SubscriptionRecord record) {
        jdbc.update(
                "INSERT INTO billing.stripe_subscriptions (subscription_id, clinic_id, customer_id, plan_code, "
                        + "extra_users, extra_storage_bytes, last_state_event_at, grace_until, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, now()) "
                        + "ON CONFLICT (subscription_id) DO UPDATE SET clinic_id = EXCLUDED.clinic_id, "
                        + "customer_id = EXCLUDED.customer_id, plan_code = EXCLUDED.plan_code, "
                        + "extra_users = EXCLUDED.extra_users, extra_storage_bytes = EXCLUDED.extra_storage_bytes, "
                        + "last_state_event_at = EXCLUDED.last_state_event_at, grace_until = EXCLUDED.grace_until, "
                        + "updated_at = now()",
                record.subscriptionId(), record.clinicId(), record.customerId(),
                record.planCode() == null ? null : record.planCode().name(),
                record.extraUsers(), record.extraStorageBytes(),
                toTimestamp(record.lastStateEventAt()), toTimestamp(record.graceUntil()));
    }

    private static SubscriptionRecord map(ResultSet rs, int rowNum) throws SQLException {
        String plan = rs.getString("plan_code");
        return new SubscriptionRecord(
                rs.getString("subscription_id"),
                rs.getObject("clinic_id", UUID.class),
                rs.getString("customer_id"),
                plan == null ? null : ClinicPlanCode.valueOf(plan),
                rs.getInt("extra_users"),
                rs.getLong("extra_storage_bytes"),
                toInstant(rs.getTimestamp("last_state_event_at")),
                toInstant(rs.getTimestamp("grace_until")));
    }

    private static Timestamp toTimestamp(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
