package com.jclinical.payments.domain.account;

import java.util.UUID;

/**
 * La clínica exige anticipo pero no tiene una cuenta de Pey activa: no se puede emitir un cobro.
 * El mensaje solo lleva el id de la clínica (sin PII ni secretos).
 */
public class PeyAccountNotConfiguredException extends IllegalStateException {

    private final transient UUID clinicId;

    public PeyAccountNotConfiguredException(UUID clinicId) {
        super("La clínica " + clinicId + " no tiene una cuenta de Pey activa");
        this.clinicId = clinicId;
    }

    public UUID clinicId() {
        return clinicId;
    }
}
