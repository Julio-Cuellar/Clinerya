package com.jclinical.core.plan;

/** Se lanza cuando agregar un recurso rebasaría el límite del plan. */
public class PlanLimitExceededException extends RuntimeException {

    private final PlanLimitType limitType;
    private final long limit;
    private final long current;

    public PlanLimitExceededException(PlanLimitType limitType, long limit, long current) {
        super("Tu plan alcanzó el límite de " + label(limitType) + " (" + current + " de " + limit + ").");
        this.limitType = limitType;
        this.limit = limit;
        this.current = current;
    }

    public PlanLimitType limitType() {
        return limitType;
    }

    public long limit() {
        return limit;
    }

    public long current() {
        return current;
    }

    private static String label(PlanLimitType type) {
        return switch (type) {
            case USERS -> "usuarios";
            case ROOMS -> "consultorios";
            case STORAGE -> "almacenamiento";
        };
    }
}
