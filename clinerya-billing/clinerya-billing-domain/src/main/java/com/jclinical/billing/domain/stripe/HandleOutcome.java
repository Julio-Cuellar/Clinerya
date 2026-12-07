package com.jclinical.billing.domain.stripe;

public enum HandleOutcome {
    /** El evento cambió el plan de la clínica. */
    APPLIED,
    /** Solo se enlazó la suscripción con la clínica; no se concedió nada. */
    LINKED,
    /** La factura ya se había aplicado antes. */
    DUPLICATE_INVOICE,
    /** Llegó después de un evento más reciente de la misma suscripción. */
    STALE,
    /** No se puede asociar a una clínica o no aplica en el estado actual. */
    IGNORED
}
