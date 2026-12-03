package com.jclinical.integrations.infra.adapters.out.persistence;

import com.jclinical.integrations.domain.model.CalendarCredentials;
import com.jclinical.integrations.domain.model.ExternalCalendarEvent;
import com.jclinical.integrations.domain.model.ExternalEventStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SqlCalendarRepositoriesTest {

    @Mock SpringDataStaffCalendarCredentialsRepository credentialsJpa;
    @Mock StaffCalendarCredentialsMapper credentialsMapper;
    @InjectMocks SqlCalendarCredentialsRepository credentialsRepository;
    @Mock SpringDataExternalCalendarEventRepository eventsJpa;
    @InjectMocks SqlExternalCalendarEventRepository eventsRepository;

    @Test
    void delegatesCredentialSaveFindDeleteAndListOperationsThroughMapper() {
        UUID clinicId = UUID.randomUUID();
        UUID staffId = UUID.randomUUID();
        CalendarCredentials credentials = org.mockito.Mockito.mock(CalendarCredentials.class);
        StaffCalendarCredentialsEntity entity = new StaffCalendarCredentialsEntity();
        when(credentialsMapper.toEntity(credentials)).thenReturn(entity);
        when(credentialsJpa.save(entity)).thenReturn(entity);
        when(credentialsMapper.toDomain(entity)).thenReturn(credentials);
        assertSame(credentials, credentialsRepository.save(credentials));

        when(credentialsJpa.findByClinicIdAndStaffId(clinicId, staffId)).thenReturn(Optional.of(entity));
        when(credentialsJpa.findAll()).thenReturn(List.of(entity));
        assertEquals(Optional.of(credentials), credentialsRepository.findByClinicIdAndStaffId(clinicId, staffId));
        assertEquals(List.of(credentials), credentialsRepository.findAll());
        assertTrue(credentialsRepository.findByClinicIdAndStaffId(clinicId, UUID.randomUUID()).isEmpty());
        credentialsRepository.deleteByClinicIdAndStaffId(clinicId, staffId);
        verify(credentialsJpa).deleteByClinicIdAndStaffId(clinicId, staffId);
    }

    @Test
    void mapsExternalCalendarEventsForPersistenceQueriesAndDeletion() {
        UUID id = UUID.randomUUID();
        UUID clinicId = UUID.randomUUID();
        UUID staffId = UUID.randomUUID();
        UUID appointmentId = UUID.randomUUID();
        LocalDateTime start = LocalDateTime.now();
        ExternalCalendarEvent domain = ExternalCalendarEvent.builder().id(id).clinicId(clinicId).staffId(staffId)
                .googleEventId("google-1").summary("Consultation").description("External appointment")
                .startTime(start).endTime(start.plusHours(1)).status(ExternalEventStatus.PENDING_REVIEW)
                .linkedAppointmentId(appointmentId).createdAt(start).updatedAt(start).build();
        when(eventsJpa.save(any(ExternalCalendarEventEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
        ExternalCalendarEvent saved = eventsRepository.save(domain);
        assertEquals(id, saved.getId());
        assertEquals(clinicId, saved.getClinicId());
        assertEquals(staffId, saved.getStaffId());
        assertEquals("google-1", saved.getGoogleEventId());
        assertEquals("Consultation", saved.getSummary());
        assertEquals("External appointment", saved.getDescription());
        assertEquals(ExternalEventStatus.PENDING_REVIEW, saved.getStatus());
        assertEquals(appointmentId, saved.getLinkedAppointmentId());

        ExternalCalendarEventEntity entity = ExternalCalendarEventEntity.builder().id(id).clinicId(clinicId)
                .staffId(staffId).googleEventId("google-1").summary("Consultation").description("External appointment")
                .startTime(start).endTime(start.plusHours(1)).status(ExternalEventStatus.LINKED)
                .linkedAppointmentId(appointmentId).createdAt(start).updatedAt(start).build();
        when(eventsJpa.findById(id)).thenReturn(Optional.of(entity));
        when(eventsJpa.findByClinicIdAndGoogleEventId(clinicId, "google-1")).thenReturn(Optional.of(entity));
        when(eventsJpa.findByClinicIdAndDateRangeAndStatus(clinicId, start.minusHours(1), start.plusHours(2),
                ExternalEventStatus.LINKED)).thenReturn(List.of(entity));
        assertEquals(ExternalEventStatus.LINKED, eventsRepository.findById(id).orElseThrow().getStatus());
        assertEquals("google-1", eventsRepository.findByClinicIdAndGoogleEventId(clinicId, "google-1")
                .orElseThrow().getGoogleEventId());
        assertEquals(1, eventsRepository.findByClinicIdAndDateRangeAndStatus(clinicId, start.minusHours(1),
                start.plusHours(2), ExternalEventStatus.LINKED).size());
        assertTrue(eventsRepository.findById(UUID.randomUUID()).isEmpty());
        eventsRepository.delete(domain);
        verify(eventsJpa).delete(any(ExternalCalendarEventEntity.class));
    }
}
