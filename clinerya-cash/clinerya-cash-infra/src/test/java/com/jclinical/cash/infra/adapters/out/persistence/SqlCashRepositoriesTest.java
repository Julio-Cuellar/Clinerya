package com.jclinical.cash.infra.adapters.out.persistence;

import com.jclinical.cash.domain.model.CashExpense;
import com.jclinical.cash.domain.model.CashSession;
import com.jclinical.cash.domain.model.CashSessionStatus;
import com.jclinical.cash.domain.model.PaymentMethod;
import com.jclinical.cash.domain.model.Ticket;
import com.jclinical.cash.domain.model.TicketStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.dao.DataIntegrityViolationException;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SqlCashRepositoriesTest {

    @Mock SpringDataCashSessionRepository sessions;
    @Mock CashSessionMapper sessionMapper;
    @InjectMocks SqlCashSessionRepository sessionRepository;

    @Mock SpringDataCashExpenseRepository expenses;
    @Mock CashExpenseMapper expenseMapper;
    @InjectMocks SqlCashExpenseRepository expenseRepository;

    @Mock SpringDataTicketRepository tickets;
    @Mock SpringDataCashFolioCounterRepository folios;
    @Mock TicketMapper ticketMapper;
    @InjectMocks SqlTicketRepository ticketRepository;

    @Test
    void savesAndFindsCashSessionsThroughMapperAndJpaPort() {
        UUID clinicId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        CashSession domain = org.mockito.Mockito.mock(CashSession.class);
        CashSessionEntity entity = new CashSessionEntity();
        when(sessionMapper.toEntity(domain)).thenReturn(entity);
        when(sessions.save(entity)).thenReturn(entity);
        when(sessionMapper.toDomain(entity)).thenReturn(domain);
        assertSame(domain, sessionRepository.save(domain));

        when(sessions.findByClinicIdAndStatus(clinicId, CashSessionStatus.OPEN)).thenReturn(Optional.of(entity));
        when(sessions.findByClinicIdAndStatusForUpdate(clinicId, CashSessionStatus.OPEN)).thenReturn(Optional.of(entity));
        when(sessions.findByIdAndClinicId(sessionId, clinicId)).thenReturn(Optional.of(entity));
        when(sessions.findByClinicIdOrderByOpenedAtDesc(clinicId)).thenReturn(List.of(entity));
        assertEquals(Optional.of(domain), sessionRepository.findOpenByClinicId(clinicId));
        assertEquals(Optional.of(domain), sessionRepository.findOpenByClinicIdForUpdate(clinicId));
        assertEquals(Optional.of(domain), sessionRepository.findByIdAndClinicId(sessionId, clinicId));
        assertEquals(List.of(domain), sessionRepository.findByClinicId(clinicId));
        verify(sessions).findByClinicIdAndStatusForUpdate(clinicId, CashSessionStatus.OPEN);
    }

    @Test
    void traduceLaViolacionDelIndiceUnicoDeTurnoAbiertoAlErrorDeNegocio() {
        CashSession domain = org.mockito.Mockito.mock(CashSession.class);
        CashSessionEntity entity = new CashSessionEntity();
        when(sessionMapper.toEntity(domain)).thenReturn(entity);
        when(sessions.save(entity)).thenReturn(entity);
        // La carrera real: la segunda insercion choca con el indice unico parcial al volcarse a la BD.
        doThrow(new DataIntegrityViolationException("could not execute statement",
                new SQLException("ERROR: duplicate key value violates unique constraint "
                        + "\"ux_cash_sessions_one_open_per_clinic\"", "23505")))
                .when(sessions).flush();

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> sessionRepository.save(domain));

        assertEquals("Ya existe un turno de caja abierto para esta clínica. Ciérralo antes de abrir uno nuevo.",
                error.getMessage());
    }

    @Test
    void noTraduceOtrasViolacionesDeIntegridadComoTurnoAbierto() {
        CashSession domain = org.mockito.Mockito.mock(CashSession.class);
        CashSessionEntity entity = new CashSessionEntity();
        when(sessionMapper.toEntity(domain)).thenReturn(entity);
        when(sessions.save(entity)).thenReturn(entity);
        DataIntegrityViolationException otra = new DataIntegrityViolationException("null value",
                new SQLException("ERROR: null value in column \"clinic_id\" violates not-null constraint", "23502"));
        doThrow(otra).when(sessions).flush();

        DataIntegrityViolationException error = assertThrows(DataIntegrityViolationException.class,
                () -> sessionRepository.save(domain));

        assertSame(otra, error);
    }

    @Test
    void savesAndQueriesExpensesAndNormalizesEmptyAggregateToZero() {
        UUID clinicId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        UUID expenseId = UUID.randomUUID();
        CashExpense domain = org.mockito.Mockito.mock(CashExpense.class);
        CashExpenseEntity entity = new CashExpenseEntity();
        when(expenseMapper.toEntity(domain)).thenReturn(entity);
        when(expenses.save(entity)).thenReturn(entity);
        when(expenseMapper.toDomain(entity)).thenReturn(domain);
        assertSame(domain, expenseRepository.save(domain));
        when(expenses.findByIdAndClinicId(expenseId, clinicId)).thenReturn(Optional.of(entity));
        when(expenses.findByCashSessionIdAndClinicId(sessionId, clinicId)).thenReturn(List.of(entity));
        assertEquals(Optional.of(domain), expenseRepository.findByIdAndClinicId(expenseId, clinicId));
        assertEquals(List.of(domain), expenseRepository.findByCashSessionId(sessionId, clinicId));
        when(expenses.sumActiveAmountBySession(sessionId, com.jclinical.cash.domain.model.CashExpenseStatus.ACTIVE)).thenReturn(null);
        assertEquals(BigDecimal.ZERO, expenseRepository.sumActiveAmountBySession(sessionId));
    }

    @Test
    void queriesTicketsAndNormalizesAggregates() {
        UUID clinicId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        UUID ticketId = UUID.randomUUID();
        UUID quotationId = UUID.randomUUID();
        UUID patientId = UUID.randomUUID();
        LocalDateTime from = LocalDateTime.now().minusDays(1);
        LocalDateTime to = from.plusDays(1);
        Ticket domain = org.mockito.Mockito.mock(Ticket.class);
        TicketEntity entity = new TicketEntity();
        when(ticketMapper.toEntity(domain)).thenReturn(entity);
        when(tickets.save(entity)).thenReturn(entity);
        when(ticketMapper.toDomain(entity)).thenReturn(domain);
        assertSame(domain, ticketRepository.save(domain));
        when(tickets.findByIdAndClinicId(ticketId, clinicId)).thenReturn(Optional.of(entity));
        when(tickets.findByCashSessionIdAndClinicId(sessionId, clinicId)).thenReturn(List.of(entity));
        when(tickets.findByClinicIdAndRange(clinicId, from, to)).thenReturn(List.of(entity));
        when(tickets.findByQuotationIdAndClinicId(quotationId, clinicId)).thenReturn(List.of(entity));
        when(tickets.findByPatientIdAndClinicIdOrderByCreatedAtDesc(patientId, clinicId)).thenReturn(List.of(entity));
        assertEquals(Optional.of(domain), ticketRepository.findByIdAndClinicId(ticketId, clinicId));
        assertEquals(List.of(domain), ticketRepository.findByCashSessionId(sessionId, clinicId));
        assertEquals(List.of(domain), ticketRepository.findByClinicIdAndRange(clinicId, from, to));
        assertEquals(List.of(domain), ticketRepository.findByQuotationIdAndClinicId(quotationId, clinicId));
        assertEquals(List.of(domain), ticketRepository.findByPatientIdAndClinicId(patientId, clinicId));
        when(tickets.sumActiveCashAmountBySession(sessionId, TicketStatus.ACTIVE, PaymentMethod.CASH)).thenReturn(null);
        when(tickets.sumActiveAmountByQuotation(quotationId, clinicId, TicketStatus.ACTIVE)).thenReturn(null);
        assertEquals(BigDecimal.ZERO, ticketRepository.sumActiveCashAmountBySession(sessionId));
        assertEquals(BigDecimal.ZERO, ticketRepository.sumActiveAmountByQuotation(quotationId, clinicId));
    }

    @Test
    void allocatesFolioByIncrementingExistingOrCreatingCounter() {
        UUID clinicId = UUID.randomUUID();
        CashFolioCounterEntity existing = CashFolioCounterEntity.builder().clinicId(clinicId).lastFolio(14).build();
        when(folios.findById(clinicId)).thenReturn(Optional.of(existing));
        when(folios.save(any(CashFolioCounterEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
        assertEquals(15, ticketRepository.nextFolio(clinicId));
        assertEquals(15, existing.getLastFolio());
        verify(folios).save(existing);

        UUID newClinicId = UUID.randomUUID();
        when(folios.findById(newClinicId)).thenReturn(Optional.empty());
        assertEquals(1, ticketRepository.nextFolio(newClinicId));
        verify(folios).save(org.mockito.ArgumentMatchers.argThat(counter -> newClinicId.equals(counter.getClinicId()) && counter.getLastFolio() == 1));
    }
}
