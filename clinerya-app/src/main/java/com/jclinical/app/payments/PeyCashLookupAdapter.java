package com.jclinical.app.payments;

import com.jclinical.cash.domain.ports.out.PeyCashAccountPort;
import com.jclinical.cash.domain.ports.out.PeyTicketPatientLookupPort;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Pegamento entre Cash, Payments y Automation para registrar el anticipo cobrado (H4). Vive en el ensamblado porque
 * ningún módulo puede depender de los internos de otro: Cash solo conoce sus dos puertos de salida.
 *
 * <p>Solo lectura, una sentencia por consulta, sin bloqueos. El paciente sale de la solicitud de cita del intent
 * (la misma clínica en ambos lados); la cuenta es la cuenta bancaria CoDi de Accounting que la clínica asoció a Pey.
 * Ninguna consulta registra identificadores ni datos personales.
 */
@Component
public class PeyCashLookupAdapter implements PeyTicketPatientLookupPort, PeyCashAccountPort {

    static final String PATIENT = """
            SELECT r.patient_id
              FROM payments.payment_intents i
              JOIN automation.appointment_requests r
                ON r.id = i.appointment_request_id AND r.clinic_id = i.clinic_id
             WHERE i.id = ? AND i.clinic_id = ?
            """;

    static final String ACCOUNT = """
            SELECT cash_bank_account_id FROM payments.clinic_pey_accounts WHERE clinic_id = ? AND active
            """;

    private final JdbcTemplate jdbc;

    public PeyCashLookupAdapter(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Override
    public Optional<UUID> findPatientIdByIntentId(UUID intentId, UUID clinicId) {
        Objects.requireNonNull(intentId, "intentId");
        Objects.requireNonNull(clinicId, "clinicId");
        return jdbc.query(PATIENT, (rs, row) -> rs.getObject("patient_id", UUID.class), intentId, clinicId)
                .stream().findFirst();
    }

    @Override
    public Optional<UUID> findCashBankAccountId(UUID clinicId) {
        Objects.requireNonNull(clinicId, "clinicId");
        return jdbc.query(ACCOUNT, (rs, row) -> rs.getObject("cash_bank_account_id", UUID.class), clinicId)
                .stream().findFirst();
    }
}
