package com.jclinical.payments.infra.adapters.out.persistence;

import com.jclinical.payments.domain.account.ClinicPeyAccount;
import com.jclinical.payments.domain.account.ClinicPeyAccountPort;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;

/**
 * Cuenta de Pey por clínica en {@code payments.clinic_pey_accounts} (M1). Guardar es un upsert por
 * {@code clinic_id}; el índice único de {@code pey_account_ref} impide que una cuenta de Pey
 * pertenezca a dos clínicas (lanza {@code DuplicateKeyException}).
 */
public class JdbcClinicPeyAccountRepository implements ClinicPeyAccountPort {

    private static final String SELECT = """
            SELECT clinic_id, pey_account_ref, cash_bank_account_id, api_key_ref, active
            FROM payments.clinic_pey_accounts
            WHERE clinic_id = ?
            """;

    private static final String UPSERT = """
            INSERT INTO payments.clinic_pey_accounts
                (clinic_id, pey_account_ref, cash_bank_account_id, api_key_ref, active)
            VALUES (?, ?, ?, ?, ?)
            ON CONFLICT (clinic_id) DO UPDATE SET
                pey_account_ref = EXCLUDED.pey_account_ref,
                cash_bank_account_id = EXCLUDED.cash_bank_account_id,
                api_key_ref = EXCLUDED.api_key_ref,
                active = EXCLUDED.active,
                updated_at = now(),
                version = payments.clinic_pey_accounts.version + 1
            """;

    private final JdbcTemplate jdbc;

    public JdbcClinicPeyAccountRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<ClinicPeyAccount> findByClinic(UUID clinicId) {
        return jdbc.query(SELECT, (rs, rowNum) -> map(rs), clinicId).stream().findFirst();
    }

    @Override
    public void save(ClinicPeyAccount account) {
        jdbc.update(UPSERT, account.clinicId(), account.peyAccountRef(), account.cashBankAccountId(),
                account.apiKeyRef(), account.active());
    }

    static ClinicPeyAccount map(ResultSet rs) throws SQLException {
        return new ClinicPeyAccount(
                rs.getObject("clinic_id", UUID.class),
                rs.getString("pey_account_ref"),
                rs.getObject("cash_bank_account_id", UUID.class),
                rs.getString("api_key_ref"),
                rs.getBoolean("active"));
    }
}
