package com.jclinical.payments.domain.issuance.async;

/** Resultado de {@link IssuanceJobStore#insertIfCapacity}. */
public enum InsertJobResult {
    /** Fila creada dentro de los cupos. */
    CREATED,
    /** Ya existia un trabajo para ese intent (reentrega): no se duplica. */
    ALREADY_EXISTS,
    /** Cupo global de cola agotado: no se escribio nada. */
    GLOBAL_CAPACITY_FULL,
    /** Cupo de cola de la clinica agotado: no se escribio nada. */
    CLINIC_CAPACITY_FULL
}
