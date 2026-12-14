package com.jclinical.payments.infra.adapters.out.persistence;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Comprueba contra PostgreSQL que el trigger registra una transición una sola vez. */
@EnabledIfEnvironmentVariable(named = "AUTOMATION_IT_JDBC_URL", matches = ".+")
class JdbcDigitalPaymentsSchemaIT {
    private JdbcTemplate jdbc;

    @BeforeEach void setUp() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(System.getenv("AUTOMATION_IT_JDBC_URL"),
                System.getenv().getOrDefault("AUTOMATION_IT_JDBC_USER", "postgres"),
                System.getenv().getOrDefault("AUTOMATION_IT_JDBC_PASSWORD", "")));
        jdbc.update("DELETE FROM payments.payment_intents");
    }

    @Test void insertAndOnlyRealStatusUpdatesAreLogged() {
        jdbc.update("INSERT INTO payments.payment_intents (id, clinic_id, doctor_staff_id, appointment_request_id, " +
                        "hold_id, patient_id, patient_hmac, channel, status, amount_cents, attempt_number, max_reissues) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, 'QR', 'ISSUING', 1000, 1, 0)",
                UUID.fromString("10000000-0000-0000-0000-000000000001"), UUID.fromString("20000000-0000-0000-0000-000000000001"),
                UUID.fromString("70000000-0000-0000-0000-000000000001"), UUID.fromString("40000000-0000-0000-0000-000000000001"),
                UUID.fromString("50000000-0000-0000-0000-000000000001"), UUID.fromString("80000000-0000-0000-0000-000000000001"), "a".repeat(64));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM payments.payment_intent_status_log " +
                "WHERE intent_id=? AND NOT backfilled", Integer.class, UUID.fromString("10000000-0000-0000-0000-000000000001")));
        jdbc.update("UPDATE payments.payment_intents SET status='UNKNOWN' WHERE id=?",
                UUID.fromString("10000000-0000-0000-0000-000000000001"));
        jdbc.update("UPDATE payments.payment_intents SET failure_reason='PEY_TIMEOUT' WHERE id=?",
                UUID.fromString("10000000-0000-0000-0000-000000000001"));
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM payments.payment_intent_status_log " +
                "WHERE intent_id=? AND NOT backfilled", Integer.class, UUID.fromString("10000000-0000-0000-0000-000000000001")));
    }
}
