package com.jclinical.payments.infra.adapters.out.persistence;

import com.jclinical.payments.domain.account.ClinicPeyAccount;
import com.jclinical.payments.domain.policy.DepositPolicy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Prueba contra PostgreSQL real con M1 y F1 aplicadas. Opcional: solo corre si se define
 * {@code PAYMENTS_IT_JDBC_URL} (y, si hace falta, {@code PAYMENTS_IT_JDBC_USER} y
 * {@code PAYMENTS_IT_JDBC_PASSWORD}). Usar una base desechable: borra las dos tablas de M1.
 */
@EnabledIfEnvironmentVariable(named = "PAYMENTS_IT_JDBC_URL", matches = ".+")
class DepositPolicyAndAccountIT {

    private static final UUID CLINIC = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final UUID CLINIC_2 = UUID.fromString("20000000-0000-0000-0000-000000000002");
    private static final UUID BANK = UUID.fromString("a0000000-0000-0000-0000-000000000001");

    private JdbcTemplate jdbc;
    private JdbcClinicPeyAccountRepository accounts;
    private JdbcDepositPolicyRepository policies;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                System.getenv("PAYMENTS_IT_JDBC_URL"),
                System.getenv().getOrDefault("PAYMENTS_IT_JDBC_USER", "postgres"),
                System.getenv().getOrDefault("PAYMENTS_IT_JDBC_PASSWORD", ""));
        jdbc = new JdbcTemplate(dataSource);
        jdbc.update("DELETE FROM payments.deposit_policies");
        jdbc.update("DELETE FROM payments.clinic_pey_accounts");
        accounts = new JdbcClinicPeyAccountRepository(jdbc);
        policies = new JdbcDepositPolicyRepository(jdbc);
    }

    @Test
    void accountRoundTripAndUpsert() {
        assertEquals(Optional.empty(), accounts.findByClinic(CLINIC));

        accounts.save(new ClinicPeyAccount(CLINIC, "acct_1", BANK, true));
        assertEquals(new ClinicPeyAccount(CLINIC, "acct_1", BANK, true),
                accounts.findByClinic(CLINIC).orElseThrow());

        accounts.save(new ClinicPeyAccount(CLINIC, "acct_1", BANK, false));
        ClinicPeyAccount updated = accounts.findByClinic(CLINIC).orElseThrow();
        assertEquals(false, updated.active());
        assertEquals(1L, jdbc.queryForObject(
                "SELECT version FROM payments.clinic_pey_accounts WHERE clinic_id = ?", Long.class, CLINIC));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM payments.clinic_pey_accounts", Integer.class));
    }

    @Test
    void aPeyAccountCannotBelongToTwoClinics() {
        accounts.save(new ClinicPeyAccount(CLINIC, "acct_1", BANK, true));

        assertThrows(org.springframework.dao.DuplicateKeyException.class,
                () -> accounts.save(new ClinicPeyAccount(CLINIC_2, "acct_1", BANK, true)));
    }

    @Test
    void twoClinicsCanSaveAccountsWithoutAPeyReference() {
        ClinicPeyAccount first = new ClinicPeyAccount(CLINIC, null, BANK, true);
        ClinicPeyAccount second = new ClinicPeyAccount(CLINIC_2, null, BANK, false);
        accounts.save(new ClinicPeyAccount(CLINIC, "acct_1", BANK, true));

        accounts.save(first);
        accounts.save(second);

        assertEquals(Optional.of(first), accounts.findByClinic(CLINIC));
        assertEquals(Optional.of(second), accounts.findByClinic(CLINIC_2));
    }

    @Test
    void policyRoundTripForBothModes() {
        DepositPolicy fixed = DepositPolicy.fixed(CLINIC, true, 15_000L, Duration.ofMinutes(30));
        DepositPolicy percent = DepositPolicy.percent(CLINIC_2, false, 2_500, Duration.ofMinutes(10));

        policies.save(fixed);
        policies.save(percent);

        assertEquals(fixed, policies.findByClinic(CLINIC).orElseThrow());
        assertEquals(percent, policies.findByClinic(CLINIC_2).orElseThrow());
        assertEquals(Optional.empty(), policies.findByClinic(UUID.randomUUID()));
    }

    @Test
    void switchingModeReplacesTheOtherModesColumn() {
        policies.save(DepositPolicy.fixed(CLINIC, true, 15_000L, Duration.ofMinutes(30)));
        policies.save(DepositPolicy.percent(CLINIC, true, 1_000, Duration.ofMinutes(20)));

        DepositPolicy stored = policies.findByClinic(CLINIC).orElseThrow();
        assertEquals(1_000, stored.percentBasisPoints());
        assertTrue(stored.fixedAmountCents() == null);
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM payments.deposit_policies", Integer.class));
    }
}
