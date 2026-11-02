package com.jclinical.integrations.domain.service;

import com.jclinical.core.security.ClinicAccessDeniedException;
import com.jclinical.core.security.StaffPermission;
import com.jclinical.core.security.StaffPermissionCheckerPort;
import com.jclinical.integrations.domain.model.ExternalCalendarEvent;
import com.jclinical.integrations.domain.model.ExternalEventStatus;
import com.jclinical.integrations.domain.ports.out.ExternalCalendarEventRepositoryPort;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ManageExternalCalendarEventsServiceTest {

    @Mock private ExternalCalendarEventRepositoryPort repository;
    @Mock private StaffPermissionCheckerPort permissionChecker;

    @InjectMocks
    private ManageExternalCalendarEventsService service;

    private final UUID clinicId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final UUID eventId = UUID.randomUUID();

    private void allow() {
        when(permissionChecker.hasPermission(clinicId, userId, StaffPermission.MANAGE_INTEGRATIONS)).thenReturn(true);
    }

    private ExternalCalendarEvent event(UUID eventClinicId) {
        return ExternalCalendarEvent.builder().id(eventId).clinicId(eventClinicId)
                .status(ExternalEventStatus.PENDING_REVIEW).build();
    }

    @Test
    void operationsRejectUnauthenticatedUser() {
        LocalDateTime now = LocalDateTime.now();

        assertThrows(ClinicAccessDeniedException.class, () -> service.listPending(clinicId, null, now, now.plusDays(1)));
        assertThrows(ClinicAccessDeniedException.class, () -> service.dismiss(clinicId, null, eventId));
        assertThrows(ClinicAccessDeniedException.class,
                () -> service.markAsLinked(clinicId, null, eventId, UUID.randomUUID()));

        verifyNoInteractions(permissionChecker, repository);
    }

    @Test
    void operationsRejectUserWithoutIntegrationsPermission() {
        when(permissionChecker.hasPermission(clinicId, userId, StaffPermission.MANAGE_INTEGRATIONS)).thenReturn(false);
        LocalDateTime now = LocalDateTime.now();

        assertThrows(ClinicAccessDeniedException.class, () -> service.listPending(clinicId, userId, now, now.plusDays(1)));
        assertThrows(ClinicAccessDeniedException.class, () -> service.dismiss(clinicId, userId, eventId));
        assertThrows(ClinicAccessDeniedException.class,
                () -> service.markAsLinked(clinicId, userId, eventId, UUID.randomUUID()));

        verifyNoInteractions(repository);
    }

    @Test
    void listPendingAsksOnlyForEventsPendingReviewInTheRange() {
        allow();
        LocalDateTime from = LocalDateTime.of(2026, 6, 1, 0, 0);
        LocalDateTime to = LocalDateTime.of(2026, 6, 30, 23, 59);
        List<ExternalCalendarEvent> pending = List.of(event(clinicId));
        when(repository.findByClinicIdAndDateRangeAndStatus(clinicId, from, to, ExternalEventStatus.PENDING_REVIEW))
                .thenReturn(pending);

        assertSame(pending, service.listPending(clinicId, userId, from, to));
    }

    @Test
    void dismissFailsWhenEventDoesNotExist() {
        allow();
        when(repository.findById(eventId)).thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class, () -> service.dismiss(clinicId, userId, eventId));

        verify(repository, never()).save(any());
    }

    @Test
    void dismissRejectsEventOfAnotherClinic() {
        allow();
        when(repository.findById(eventId)).thenReturn(Optional.of(event(UUID.randomUUID())));

        assertThrows(IllegalArgumentException.class, () -> service.dismiss(clinicId, userId, eventId));

        verify(repository, never()).save(any());
    }

    @Test
    void dismissMarksEventAsDismissed() {
        allow();
        ExternalCalendarEvent pending = event(clinicId);
        when(repository.findById(eventId)).thenReturn(Optional.of(pending));

        service.dismiss(clinicId, userId, eventId);

        assertEquals(ExternalEventStatus.DISMISSED, pending.getStatus());
        assertNotNull(pending.getUpdatedAt());
        verify(repository).save(pending);
    }

    @Test
    void markAsLinkedFailsWhenEventDoesNotExist() {
        allow();
        when(repository.findById(eventId)).thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class,
                () -> service.markAsLinked(clinicId, userId, eventId, UUID.randomUUID()));
    }

    @Test
    void markAsLinkedRejectsEventOfAnotherClinic() {
        allow();
        when(repository.findById(eventId)).thenReturn(Optional.of(event(UUID.randomUUID())));

        assertThrows(IllegalArgumentException.class,
                () -> service.markAsLinked(clinicId, userId, eventId, UUID.randomUUID()));

        verify(repository, never()).save(any());
    }

    @Test
    void markAsLinkedStoresAppointmentAndLinkedStatus() {
        allow();
        UUID appointmentId = UUID.randomUUID();
        ExternalCalendarEvent pending = event(clinicId);
        when(repository.findById(eventId)).thenReturn(Optional.of(pending));

        service.markAsLinked(clinicId, userId, eventId, appointmentId);

        assertEquals(ExternalEventStatus.LINKED, pending.getStatus());
        assertEquals(appointmentId, pending.getLinkedAppointmentId());
        verify(repository).save(pending);
    }
}
