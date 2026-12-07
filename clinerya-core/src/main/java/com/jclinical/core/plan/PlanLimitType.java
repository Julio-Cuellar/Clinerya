package com.jclinical.core.plan;

/** Recursos que un plan limita. */
public enum PlanLimitType {
    /** Colaboradores además del propietario. */
    USERS,
    /** Consultorios activos. */
    ROOMS,
    /** Almacenamiento de archivos, en bytes. */
    STORAGE
}
