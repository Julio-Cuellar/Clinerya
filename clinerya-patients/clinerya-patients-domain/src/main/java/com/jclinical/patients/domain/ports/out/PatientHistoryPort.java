package com.jclinical.patients.domain.ports.out;

import java.util.UUID;

@FunctionalInterface
public interface PatientHistoryPort {

    boolean hasHistory(UUID patientId, UUID clinicId);
}
