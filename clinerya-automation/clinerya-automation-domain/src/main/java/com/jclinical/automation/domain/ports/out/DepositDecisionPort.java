package com.jclinical.automation.domain.ports.out;

import com.jclinical.automation.domain.model.AppointmentRequest;

/**
 * Decide si una solicitud de cita exige anticipo y de cuanto (C-3). La politica real vive en Payments
 * (B2/A3); Automation solo la consulta por este puerto. El adaptador por defecto responde «sin anticipo», de
 * modo que mientras no exista la politica el comportamiento no cambia.
 * <p>
 * Contrato: sin efectos secundarios y sin estado; se invoca dentro de la transaccion que mueve la solicitud,
 * asi que debe ser rapido y no llamar a servicios externos. La regla «sin anticipo cuando
 * {@code replacesAppointmentId != null}» (reprogramaciones, O-M) la aplica el dominio antes de consultar este
 * puerto: ningun adaptador puede contradecirla.
 */
public interface DepositDecisionPort {

    /** @return la decision para la solicitud; nunca {@code null}. */
    DepositDecision decide(AppointmentRequest request);

    /**
     * Anticipo exigido en centavos de MXN ({@code long}); 0 significa sin anticipo.
     */
    record DepositDecision(long depositCents) {

        public static final DepositDecision NONE = new DepositDecision(0L);

        public DepositDecision {
            if (depositCents < 0) {
                throw new IllegalArgumentException("El anticipo no puede ser negativo.");
            }
        }

        public boolean required() {
            return depositCents > 0;
        }
    }
}
