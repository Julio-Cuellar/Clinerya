package com.jclinical.patients.domain.ports.in;

import java.util.UUID;

public interface DeletePatientUseCase {
    boolean deletePatient(UUID id);

    /** Temporary overload for the history-aware deletion flow. */
    default boolean deletePatient(UUID id, UUID clinicId) {
        return deletePatient(id);
    }
}
