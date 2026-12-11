package com.jclinical.app.patients;

import com.jclinical.agenda.domain.ports.out.AppointmentRepositoryPort;
import com.jclinical.cash.domain.ports.out.TicketRepositoryPort;
import com.jclinical.patients.domain.ports.out.PatientHistoryPort;
import com.jclinical.records.domain.ports.out.ClinicalNoteRepositoryPort;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** Checks patient history through clinic-scoped persistence ports, independent of the current user's read permissions. */
@Component
public class PatientHistoryAdapter implements PatientHistoryPort {

    private final AppointmentRepositoryPort appointments;
    private final ClinicalNoteRepositoryPort clinicalNotes;
    private final TicketRepositoryPort tickets;

    public PatientHistoryAdapter(@Lazy AppointmentRepositoryPort appointments,
                                 @Lazy ClinicalNoteRepositoryPort clinicalNotes,
                                 @Lazy TicketRepositoryPort tickets) {
        this.appointments = appointments;
        this.clinicalNotes = clinicalNotes;
        this.tickets = tickets;
    }

    @Override
    public boolean hasHistory(UUID patientId, UUID clinicId) {
        if (!appointments.findByPatientIdAndClinicId(patientId, clinicId).isEmpty()) {
            return true;
        }
        if (!clinicalNotes.findByPatientIdAndClinicIdOrderByCreatedAtDesc(patientId, clinicId).isEmpty()) {
            return true;
        }
        return !tickets.findByPatientIdAndClinicId(patientId, clinicId).isEmpty();
    }
}
