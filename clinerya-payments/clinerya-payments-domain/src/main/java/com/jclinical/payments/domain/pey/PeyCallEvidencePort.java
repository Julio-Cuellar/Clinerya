package com.jclinical.payments.domain.pey;

/** Registra la evidencia de cada llamada a Pey. Una falla al registrar JAMÁS debe cambiar el resultado de la llamada. */
public interface PeyCallEvidencePort {

    /** No registra nada (pruebas y módulos sin persistencia). */
    PeyCallEvidencePort NOOP = evidence -> { };

    /** Guarda la evidencia sin transacción ajena (autocommit). Las implementaciones capturan sus propios errores. */
    void record(PeyCallEvidence evidence);
}
