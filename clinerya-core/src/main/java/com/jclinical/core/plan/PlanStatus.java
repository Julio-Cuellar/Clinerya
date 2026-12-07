package com.jclinical.core.plan;

/** Estado de vigencia del plan de una clínica. */
public enum PlanStatus {
    ACTIVE,
    /** Pago vencido, con 7 días de gracia: todo sigue funcionando. */
    GRACE,
    /** Gracia agotada: solo lectura. */
    LAPSED
}
