package com.jclinical.agenda.domain.model;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AppointmentStatusTest {

    @Test
    void onlyCompletedIsAttended() {
        Set<AppointmentStatus> attended = Arrays.stream(AppointmentStatus.values())
                .filter(AppointmentStatus::isAttended).collect(Collectors.toSet());

        assertEquals(Set.of(AppointmentStatus.COMPLETED), attended);
    }

    @Test
    void terminalStatesAreTheOnesWithoutTargets() {
        Set<AppointmentStatus> terminal = Arrays.stream(AppointmentStatus.values())
                .filter(AppointmentStatus::isTerminal).collect(Collectors.toSet());

        assertEquals(Set.of(AppointmentStatus.COMPLETED, AppointmentStatus.CANCELLED, AppointmentStatus.NO_SHOW), terminal);
    }

    @Test
    void noStatusCanTransitionToItselfAndEveryStatusHasAUniqueSpanishLabel() {
        for (AppointmentStatus status : AppointmentStatus.values()) {
            assertFalse(status.canTransitionTo(status), status + " -> " + status);
            assertFalse(status.label().isBlank());
        }
        assertEquals(AppointmentStatus.values().length,
                Arrays.stream(AppointmentStatus.values()).map(AppointmentStatus::label).distinct().count());
    }

    @Test
    void theOnlyWayToCompleteIsThroughConfirmed() {
        Set<AppointmentStatus> canComplete = Arrays.stream(AppointmentStatus.values())
                .filter(status -> status.canTransitionTo(AppointmentStatus.COMPLETED)).collect(Collectors.toSet());

        assertEquals(Set.of(AppointmentStatus.CONFIRMED), canComplete);
        assertTrue(AppointmentStatus.SCHEDULED.canTransitionTo(AppointmentStatus.CONFIRMED));
    }
}
