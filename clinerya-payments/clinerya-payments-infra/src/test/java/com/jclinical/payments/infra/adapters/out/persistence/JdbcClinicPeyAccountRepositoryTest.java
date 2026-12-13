package com.jclinical.payments.infra.adapters.out.persistence;

import com.jclinical.payments.domain.account.ClinicPeyAccount;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Pruebas sin base de datos: SQL y mapeo. La semántica contra PostgreSQL real está en el *IT. */
class JdbcClinicPeyAccountRepositoryTest {

    private static final UUID CLINIC = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final UUID BANK = UUID.fromString("a0000000-0000-0000-0000-000000000001");

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final JdbcClinicPeyAccountRepository repository = new JdbcClinicPeyAccountRepository(jdbc);

    @Test
    void mapsARowIntoAnAccount() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("clinic_id", UUID.class)).thenReturn(CLINIC);
        when(rs.getString("pey_account_ref")).thenReturn("acct_1");
        when(rs.getObject("cash_bank_account_id", UUID.class)).thenReturn(BANK);
        when(rs.getBoolean("active")).thenReturn(true);

        ClinicPeyAccount account = JdbcClinicPeyAccountRepository.map(rs);

        assertEquals(new ClinicPeyAccount(CLINIC, "acct_1", BANK, true), account);
    }

    @Test
    void mapsAnAccountWithNoPeyReference() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("clinic_id", UUID.class)).thenReturn(CLINIC);
        when(rs.getObject("cash_bank_account_id", UUID.class)).thenReturn(BANK);

        assertEquals(new ClinicPeyAccount(CLINIC, null, BANK, false), JdbcClinicPeyAccountRepository.map(rs));
    }

    @Test
    @SuppressWarnings("unchecked")
    void findReturnsEmptyWhenTheClinicHasNoAccount() {
        when(jdbc.query(anyString(), any(RowMapper.class), eq(CLINIC))).thenReturn(List.of());

        assertTrue(repository.findByClinic(CLINIC).isEmpty());
    }

    @Test
    @SuppressWarnings("unchecked")
    void findReturnsTheStoredAccount() {
        ClinicPeyAccount stored = new ClinicPeyAccount(CLINIC, "acct_1", BANK, true);
        when(jdbc.query(anyString(), any(RowMapper.class), eq(CLINIC))).thenReturn(List.of(stored));

        assertEquals(Optional.of(stored), repository.findByClinic(CLINIC));
    }

    @Test
    void saveIsAnUpsertByClinicThatBumpsTheVersion() {
        repository.save(new ClinicPeyAccount(CLINIC, "acct_1", BANK, false));

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(sql.capture(), eq(CLINIC), eq("acct_1"), eq(BANK), eq(false));
        assertTrue(sql.getValue().contains("ON CONFLICT (clinic_id) DO UPDATE"));
        assertTrue(sql.getValue().contains("version = payments.clinic_pey_accounts.version + 1"));
        assertTrue(sql.getValue().contains("payments.clinic_pey_accounts"));
    }

    @Test
    void saveBindsANullPeyReference() {
        repository.save(new ClinicPeyAccount(CLINIC, null, BANK, true));

        verify(jdbc).update(anyString(), eq(CLINIC), eq(null), eq(BANK), eq(true));
    }
}
