package com.jclinical.integrations.infra.adapters.in.web;

import com.jclinical.integrations.domain.model.ExternalCalendarEvent;
import com.jclinical.integrations.domain.ports.in.ManageExternalCalendarEventsUseCase;
import com.jclinical.integrations.infra.service.ExternalEventLinkingOrchestrator;
import com.jclinical.users.infra.security.CurrentUserResolver;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ExternalCalendarEventControllerTest {

    @Mock ManageExternalCalendarEventsUseCase externalEvents;
    @Mock ExternalEventLinkingOrchestrator linkingOrchestrator;
    @Mock CurrentUserResolver currentUserResolver;

    @Test
    void listsLinksAndDismissesExternalEventsUsingCurrentUser() {
        ExternalCalendarEventController controller = new ExternalCalendarEventController(externalEvents, linkingOrchestrator, currentUserResolver);
        UUID clinicId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID patientId = UUID.randomUUID();
        LocalDateTime from = LocalDateTime.now();
        LocalDateTime to = from.plusDays(1);
        ExternalCalendarEvent event = ExternalCalendarEvent.builder().id(eventId).clinicId(clinicId).summary("Review").build();
        when(currentUserResolver.getCurrentUserId()).thenReturn(userId);
        when(externalEvents.listPending(clinicId, userId, from, to)).thenReturn(List.of(event));

        var pending = controller.listPending(clinicId, from, to);
        ExternalCalendarEventController.LinkEventRequest request = new ExternalCalendarEventController.LinkEventRequest();
        request.setPatientId(patientId);
        request.setReason("Requested visit");
        assertEquals(HttpStatus.OK, controller.link(clinicId, eventId, request).getStatusCode());
        assertEquals(HttpStatus.OK, controller.dismiss(clinicId, eventId).getStatusCode());
        assertEquals(List.of(event), pending.getBody());
        verify(linkingOrchestrator).linkEventToPatient(clinicId, userId, eventId, patientId, "Requested visit");
        verify(externalEvents).dismiss(clinicId, userId, eventId);
    }
}
