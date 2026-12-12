package com.jclinical.payments.domain.account;

import java.util.Optional;
import java.util.UUID;

/**
 * Persistencia de la cuenta de Pey por clínica ({@code payments.clinic_pey_accounts}, M1).
 */
public interface ClinicPeyAccountPort {

    /**
     * @param clinicId clínica
     * @return la cuenta de la clínica (activa o no), o vacío si no tiene
     */
    Optional<ClinicPeyAccount> findByClinic(UUID clinicId);

    /**
     * Crea o reemplaza la cuenta de la clínica (una por clínica). Idempotente: guardar dos veces el
     * mismo valor deja el mismo estado. Efecto: escribe una fila; no llama a Pey.
     */
    void save(ClinicPeyAccount account);
}
