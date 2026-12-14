package com.jclinical.payments.infra.adapters.out.persistence;

import com.jclinical.payments.domain.pey.PeyCallEvidence;
import com.jclinical.payments.domain.pey.PeyCallEvidencePort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.Objects;

/** Inserta evidencia redactada en una conexión propia con autocommit, independiente de la transacción llamadora. */
public final class JdbcPeyCallEvidence implements PeyCallEvidencePort {
    private static final Logger LOG = LoggerFactory.getLogger(JdbcPeyCallEvidence.class);
    private static final String INSERT = """
            INSERT INTO payments.pey_call_evidence
                (id, clinic_id, intent_id, operation, started_at, duration_ms, http_status, outcome,
                 cause_code, error_excerpt, response_fields, exception_type, charge_ref_last4)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;
    private final DataSource dataSource;

    public JdbcPeyCallEvidence(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource);
    }

    @Override
    public void record(PeyCallEvidence evidence) {
        Objects.requireNonNull(evidence);
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(true);
            try (PreparedStatement statement = connection.prepareStatement(INSERT)) {
                statement.setObject(1, evidence.id());
                statement.setObject(2, evidence.clinicId());
                statement.setObject(3, evidence.intentId());
                statement.setString(4, evidence.operation().name());
                statement.setTimestamp(5, Timestamp.from(evidence.startedAt()));
                statement.setLong(6, evidence.durationMs());
                if (evidence.httpStatus() == null) statement.setNull(7, java.sql.Types.INTEGER);
                else statement.setInt(7, evidence.httpStatus());
                statement.setString(8, evidence.outcome().name());
                statement.setString(9, evidence.causeCode());
                statement.setString(10, evidence.errorExcerpt());
                statement.setString(11, evidence.responseFields());
                statement.setString(12, evidence.exceptionType());
                statement.setString(13, evidence.chargeRefLast4());
                statement.executeUpdate();
            }
        } catch (Exception e) {
            // La evidencia es auxiliar: el fallo no debe propagarse al adaptador de emisión.
            LOG.warn("No se pudo persistir evidencia de Pey: {}", e.getClass().getSimpleName());
        }
    }
}
