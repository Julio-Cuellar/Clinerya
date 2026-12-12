package com.jclinical.payments.infra.adapters.out.persistence;

import com.jclinical.payments.domain.policy.DepositMode;
import com.jclinical.payments.domain.policy.DepositPolicy;
import com.jclinical.payments.domain.policy.DepositPolicyPort;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

/**
 * Política de anticipo por clínica en {@code payments.deposit_policies} (M1). Montos en centavos,
 * porcentaje en puntos base y vigencia del QR en segundos. Guardar es un upsert por {@code clinic_id}.
 */
public class JdbcDepositPolicyRepository implements DepositPolicyPort {

    private static final String SELECT = """
            SELECT clinic_id, enabled, mode, fixed_amount_cents, percent_basis_points, qr_ttl_seconds
            FROM payments.deposit_policies
            WHERE clinic_id = ?
            """;

    private static final String UPSERT = """
            INSERT INTO payments.deposit_policies
                (clinic_id, enabled, mode, fixed_amount_cents, percent_basis_points, qr_ttl_seconds)
            VALUES (?, ?, ?, ?, ?, ?)
            ON CONFLICT (clinic_id) DO UPDATE SET
                enabled = EXCLUDED.enabled,
                mode = EXCLUDED.mode,
                fixed_amount_cents = EXCLUDED.fixed_amount_cents,
                percent_basis_points = EXCLUDED.percent_basis_points,
                qr_ttl_seconds = EXCLUDED.qr_ttl_seconds,
                updated_at = now(),
                version = payments.deposit_policies.version + 1
            """;

    private final JdbcTemplate jdbc;

    public JdbcDepositPolicyRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<DepositPolicy> findByClinic(UUID clinicId) {
        return jdbc.query(SELECT, (rs, rowNum) -> map(rs), clinicId).stream().findFirst();
    }

    @Override
    public void save(DepositPolicy policy) {
        jdbc.update(UPSERT, policy.clinicId(), policy.enabled(), policy.mode().name(),
                policy.fixedAmountCents(), policy.percentBasisPoints(), (int) policy.qrTtl().toSeconds());
    }

    static DepositPolicy map(ResultSet rs) throws SQLException {
        return new DepositPolicy(
                rs.getObject("clinic_id", UUID.class),
                rs.getBoolean("enabled"),
                DepositMode.valueOf(rs.getString("mode")),
                rs.getObject("fixed_amount_cents", Long.class),
                rs.getObject("percent_basis_points", Integer.class),
                Duration.ofSeconds(rs.getInt("qr_ttl_seconds")));
    }
}
