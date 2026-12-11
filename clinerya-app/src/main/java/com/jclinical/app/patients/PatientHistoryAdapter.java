package com.jclinical.app.patients;

import com.jclinical.agenda.domain.ports.in.ManageAppointmentsUseCase;
import com.jclinical.cash.domain.ports.in.ManageTicketsUseCase;
import com.jclinical.patients.domain.ports.out.PatientHistoryPort;
import com.jclinical.records.domain.ports.in.ManageClinicalNoteUseCase;
import com.jclinical.users.infra.security.CurrentUserResolver;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** Consults each module through its permission-aware public use case. */
@Component
public class PatientHistoryAdapter implements PatientHistoryPort {

    private final ManageAppointmentsUseCase appointments;
    private final ManageClinicalNoteUseCase clinicalNotes;
    private final ManageTicketsUseCase tickets;
    private final CurrentUserResolver currentUserResolver;

    public PatientHistoryAdapter(@Lazy ManageAppointmentsUseCase appointments,
                                 @Lazy ManageClinicalNoteUseCase clinicalNotes,
                                 @Lazy ManageTicketsUseCase tickets,
                                 CurrentUserResolver currentUserResolver) {
        this.appointments = appointments;
        this.clinicalNotes = clinicalNotes;
        this.tickets = tickets;
        this.currentUserResolver = currentUserResolver;
    }

    @Override
    public boolean hasHistory(UUID patientId, UUID clinicId) {
        UUID actingUserId = currentUserResolver.getCurrentUserId();
        if (!appointments.listByPatient(actingUserId, patientId, clinicId).isEmpty()) {
            return true;
        }
        if (!clinicalNotes.getClinicalNotesByPatient(patientId, clinicId, actingUserId).isEmpty()) {
            return true;
        }
        return !tickets.listByPatient(actingUserId, patientId, clinicId).isEmpty();
    }
}
