package com.jclinical.app.payments;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class PeyCashLookupAdapterTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final PeyCashLookupAdapter adapter = new PeyCashLookupAdapter(jdbc);
    private final UUID clinic = UUID.randomUUID();
    private final UUID intent = UUID.randomUUID();
    private final UUID patient = UUID.randomUUID();

    @SuppressWarnings("unchecked")
    @Test
    void theAccountOnlyComesFromAnActivePeyAccountOfThatClinic() {
        UUID account = UUID.randomUUID();
        when(jdbc.query(eq(PeyCashLookupAdapter.ACCOUNT), any(RowMapper.class), eq(clinic)))
                .thenReturn(List.of(account));

        assertEquals(Optional.of(account), adapter.findCashBankAccountId(clinic));
        assertTrue(PeyCashLookupAdapter.ACCOUNT.contains("AND active"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void aClinicWithoutPeyAccountHasNoAccount() {
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class))).thenReturn(List.of());

        assertEquals(Optional.empty(), adapter.findCashBankAccountId(clinic));
    }

    @SuppressWarnings("unchecked")
    @Test
    void thePatientIsReadFromTheRequestOfTheSameClinicAndNeverAcrossClinics() {
        when(jdbc.query(eq(PeyCashLookupAdapter.PATIENT), any(RowMapper.class), eq(intent), eq(clinic)))
                .thenReturn(List.of(patient));

        assertEquals(Optional.of(patient), adapter.findPatientIdByIntentId(intent, clinic));
        assertTrue(PeyCashLookupAdapter.PATIENT.contains("r.clinic_id = i.clinic_id"));
        assertTrue(PeyCashLookupAdapter.PATIENT.contains("i.clinic_id = ?"));
    }
}
