package com.jclinical.agenda.domain.model;

import java.util.Set;
import java.util.stream.Collectors;

/**
 * Estados de una cita y, en un solo lugar, la tabla de transiciones permitidas:
 * SCHEDULED -> CONFIRMED -> COMPLETED; desde un estado vivo tambien se puede cancelar o marcar
 * "No asistio". COMPLETED, CANCELLED y NO_SHOW son terminales.
 */
public enum AppointmentStatus {
    SCHEDULED("Programada"),
    CONFIRMED("Confirmada"),
    COMPLETED("Completada"),
    CANCELLED("Cancelada"),
    NO_SHOW("No asistió");

    private final String label;

    AppointmentStatus(String label) {
        this.label = label;
    }

    /** Nombre en espanol para mensajes al usuario. */
    public String label() {
        return label;
    }

    /** Estados a los que se puede pasar desde este. */
    public Set<AppointmentStatus> allowedTargets() {
        return switch (this) {
            case SCHEDULED -> Set.of(CONFIRMED, CANCELLED, NO_SHOW);
            case CONFIRMED -> Set.of(COMPLETED, CANCELLED, NO_SHOW);
            case COMPLETED, CANCELLED, NO_SHOW -> Set.of();
        };
    }

    public boolean canTransitionTo(AppointmentStatus target) {
        return allowedTargets().contains(target);
    }

    public boolean isTerminal() {
        return allowedTargets().isEmpty();
    }

    /** La cita ya se atendio: forma parte del historial clinico y de cobro y no se borra. */
    public boolean isAttended() {
        return this == COMPLETED;
    }

    String allowedTargetsLabels() {
        return allowedTargets().stream().sorted().map(AppointmentStatus::label).collect(Collectors.joining(", "));
    }
}
