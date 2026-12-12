package com.jclinical.payments.infra.adapters.out.persistence;

import com.jclinical.payments.domain.policy.DepositMode;
import com.jclinical.payments.domain.policy.DepositPolicy;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JdbcDepositPolicyRepositoryTest {

    private static final UUID CLINIC = UUID.fromString("20000000-0000-0000-0000-000000000001");

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final JdbcDepositPolicyRepository repository = new JdbcDepositPolicyRepository(jdbc);

    private static ResultSet row(String mode, Long fixed, Integer basisPoints, int ttlSeconds, boolean enabled)
            throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("clinic_id", UUID.class)).thenReturn(CLINIC);
        when(rs.getBoolean("enabled")).thenReturn(enabled);
        when(rs.getString("mode")).thenReturn(mode);
        when(rs.getObject("fixed_amount_cents", Long.class)).thenReturn(fixed);
        when(rs.getObject("percent_basis_points", Integer.class)).thenReturn(basisPoints);
        when(rs.getInt("qr_ttl_seconds")).thenReturn(ttlSeconds);
        return rs;
    }

    @Test
    void mapsAFixedRow() throws SQLException {
        DepositPolicy policy = JdbcDepositPolicyRepository.map(row("FIXED", 15_000L, null, 1800, true));

        assertEquals(DepositPolicy.fixed(CLINIC, true, 15_000L, Duration.ofMinutes(30)), policy);
        assertNull(policy.percentBasisPoints());
    }

    @Test
    void mapsAPercentRow() throws SQLException {
        DepositPolicy policy = JdbcDepositPolicyRepository.map(row("PERCENT", null, 2500, 600, false));

        assertEquals(DepositMode.PERCENT, policy.mode());
        assertEquals(2500, policy.percentBasisPoints());
        assertEquals(Duration.ofMinutes(10), policy.qrTtl());
    }

    @Test
    @SuppressWarnings("unchecked")
    void findReturnsEmptyOrTheStoredPolicy() {
        DepositPolicy stored = DepositPolicy.percent(CLINIC, true, 2500, Duration.ofMinutes(10));
        when(jdbc.query(anyString(), any(RowMapper.class), eq(CLINIC))).thenReturn(List.of()).thenReturn(List.of(stored));

        assertTrue(repository.findByClinic(CLINIC).isEmpty());
        assertEquals(Optional.of(stored), repository.findByClinic(CLINIC));
    }

    @Test
    void saveIsAnUpsertByClinicStoringCentsAndSeconds() {
        repository.save(DepositPolicy.fixed(CLINIC, true, 15_000L, Duration.ofMinutes(30)));

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(sql.capture(), eq(CLINIC), eq(true), eq("FIXED"), eq(15_000L), eq((Integer) null), eq(1800));
        assertTrue(sql.getValue().contains("ON CONFLICT (clinic_id) DO UPDATE"));
        assertTrue(sql.getValue().contains("version = payments.deposit_policies.version + 1"));
    }
}
