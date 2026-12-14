package com.jclinical.payments.infra.adapters.out.persistence;

import com.jclinical.payments.domain.pey.PeyCallEvidence;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Persistencia append-only de evidencia de Pey en PostgreSQL. */
@EnabledIfEnvironmentVariable(named = "AUTOMATION_IT_JDBC_URL", matches = ".+")
class JdbcPeyCallEvidenceIT {
    private static final UUID CLINIC = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private DataSource source;
    private JdbcTemplate jdbc;

    @BeforeEach void setUp() {
        source = new DriverManagerDataSource(System.getenv("AUTOMATION_IT_JDBC_URL"),
                System.getenv().getOrDefault("AUTOMATION_IT_JDBC_USER", "postgres"),
                System.getenv().getOrDefault("AUTOMATION_IT_JDBC_PASSWORD", ""));
        jdbc = new JdbcTemplate(source);
        jdbc.update("DELETE FROM payments.pey_call_evidence");
    }

    @Test void storesOnlyBoundedEvidenceFieldsAndAllowsMissingIntent() {
        var store = new JdbcPeyCallEvidence(source);
        UUID id = UUID.randomUUID();
        store.record(new PeyCallEvidence(id, CLINIC, null, PeyCallEvidence.Operation.LOOKUP_QR,
                Instant.parse("2026-12-13T12:00:00Z"), 81, 429, PeyCallEvidence.Outcome.INCONCLUSIVE,
                "PEY_RATE_LIMITED", "rate limited", null, null, "ab12"));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM payments.pey_call_evidence WHERE id=? AND clinic_id=? " +
                "AND intent_id IS NULL AND charge_ref_last4='ab12'", Integer.class, id, CLINIC));
    }
}
