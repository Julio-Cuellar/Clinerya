package com.jclinical.payments.infra.settings;

import com.jclinical.payments.domain.settings.PeySettingsAuditPort.Action;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfEnvironmentVariable(named = "PAYMENTS_IT_JDBC_URL", matches = ".+")
class JdbcPeySettingsAuditIT {

    @Test
    void storesOnlyAuditMetadataAndParticipatesInTheTransaction() {
        var dataSource = new DriverManagerDataSource(System.getenv("PAYMENTS_IT_JDBC_URL"),
                System.getenv("PAYMENTS_IT_JDBC_USER"), System.getenv("PAYMENTS_IT_JDBC_PASSWORD"));
        var jdbc = new JdbcTemplate(dataSource);
        var audit = new JdbcPeySettingsAudit(jdbc);
        var tx = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        UUID clinicId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        Instant instant = Instant.parse("2026-12-14T12:00:00Z");

        tx.executeWithoutResult(status -> audit.record(clinicId, userId, Action.CREDENTIALS_UPDATED, instant));
        tx.executeWithoutResult(status -> {
            audit.record(clinicId, userId, Action.CONNECTION_TESTED, instant);
            status.setRollbackOnly();
        });

        assertThat(jdbc.query("""
                SELECT id, user_id, action, at FROM payments.pey_settings_audit WHERE clinic_id = ?
                """, (rs, row) -> new AuditRow(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class),
                rs.getString("action"), rs.getObject("at", OffsetDateTime.class).toInstant()), clinicId))
                .singleElement().satisfies(row -> {
                    assertThat(row.id()).isNotNull();
                    assertThat(row.userId()).isEqualTo(userId);
                    assertThat(row.action()).isEqualTo(Action.CREDENTIALS_UPDATED.name());
                    assertThat(row.at()).isEqualTo(instant);
                });
    }

    private record AuditRow(UUID id, UUID userId, String action, Instant at) {}
}
