package com.jclinical.agenda.infra.config;

import com.jclinical.agenda.domain.model.BookableSlot;
import com.jclinical.agenda.domain.service.OnlineBookingService;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * El chatbot llega a la agenda por esta envoltura (@Primary). Si no pasa la duracion del servicio, la
 * busqueda cae en la variante sin duracion y ofrece cupos del largo de la rejilla de la clinica.
 */
class TransactionalOnlineBookingUseCaseTest {

    @Test
    void findAvailableSlotsPassesTheServiceDurationToTheDomainService() {
        OnlineBookingService service = mock(OnlineBookingService.class);
        TransactionalOnlineBookingUseCase useCase = new TransactionalOnlineBookingUseCase(service);
        UUID clinicId = UUID.randomUUID();
        UUID doctorId = UUID.randomUUID();
        LocalDate from = LocalDate.of(2026, 12, 10);
        List<BookableSlot> slots = List.of(new BookableSlot(
                LocalDateTime.of(2026, 12, 10, 9, 0), LocalDateTime.of(2026, 12, 10, 10, 30)));
        when(service.findAvailableSlots(clinicId, doctorId, from, 7, 10, 90)).thenReturn(slots);

        List<BookableSlot> result = useCase.findAvailableSlots(clinicId, doctorId, from, 7, 10, 90);

        assertEquals(slots, result);
        verify(service).findAvailableSlots(clinicId, doctorId, from, 7, 10, 90);
        verify(service, never()).findAvailableSlots(clinicId, doctorId, from, 7, 10);
    }

    @Test
    void renewHoldDelegatesToTheDomainServiceInsideATransaction() throws NoSuchMethodException {
        OnlineBookingService service = mock(OnlineBookingService.class);
        TransactionalOnlineBookingUseCase useCase = new TransactionalOnlineBookingUseCase(service);
        UUID clinicId = UUID.randomUUID();
        UUID holdId = UUID.randomUUID();
        java.time.Instant requested = java.time.Instant.parse("2026-12-12T10:00:00Z");
        com.jclinical.agenda.domain.model.SlotHold renewed = mock(com.jclinical.agenda.domain.model.SlotHold.class);
        when(service.renewHold(clinicId, holdId, requested)).thenReturn(renewed);

        assertEquals(renewed, useCase.renewHold(clinicId, holdId, requested));

        org.springframework.transaction.annotation.Transactional transactional = TransactionalOnlineBookingUseCase.class
                .getMethod("renewHold", UUID.class, UUID.class, java.time.Instant.class)
                .getAnnotation(org.springframework.transaction.annotation.Transactional.class);
        assertEquals(false, transactional.readOnly(), "la renovacion escribe y toma el bloqueo del medico");
    }
}
