package com.jclinical.core.plan;

/** La clínica tiene el plan vencido (LAPSED) y está en solo lectura: ninguna escritura se acepta. */
public class PlanReadOnlyException extends RuntimeException {

    public PlanReadOnlyException() {
        super("El plan de esta clínica venció y está en modo solo lectura. Reactiva tu suscripción para volver a editar.");
    }
}
