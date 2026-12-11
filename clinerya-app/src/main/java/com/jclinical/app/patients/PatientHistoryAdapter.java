package com.jclinical.app.patients;

import com.jclinical.agenda.domain.ports.in.ManageAppointmentsUseCase;
import com.jclinical.cash.domain.ports.in.ManageTicketsUseCase;
import com.jclinical.patients.domain.ports.out.PatientHistoryPort;
import com.jclinical.records.domain.ports.in.ManageClinicalNoteUseCase;
import com.jclinical.users.infra.security.CurrentUserResolver;

import java.util.UUID;

/** Staged adapter shell for history checks; behavior is intentionally left for the implementation phase. */
public class PatientHistoryAdapter implements PatientHistoryPort {

    public PatientHistoryAdapter(ManageAppointmentsUseCase appointments,
                                 ManageClinicalNoteUseCase clinicalNotes,
                                 ManageTicketsUseCase tickets,
                                 CurrentUserResolver currentUserResolver) {
    }

    @Override
    public boolean hasHistory(UUID patientId, UUID clinicId) {
        return false;
    }
}
