package com.jclinical.cash.domain.service;

import com.jclinical.cash.domain.model.CashSession;
import com.jclinical.cash.domain.model.CashSessionStatus;
import com.jclinical.cash.domain.model.PaymentLine;
import com.jclinical.cash.domain.model.PaymentMethod;
import com.jclinical.cash.domain.model.Ticket;
import com.jclinical.cash.domain.model.TicketStatus;
import com.jclinical.cash.domain.ports.in.ManageTicketsUseCase.PaymentLineCommand;
import com.jclinical.cash.domain.ports.in.ManageTicketsUseCase.CollectPendingTicketCommand;
import com.jclinical.cash.domain.ports.in.ManageTicketsUseCase.CreatePendingTicketCommand;
import com.jclinical.cash.domain.ports.in.ManageTicketsUseCase.QuotationBalance;
import com.jclinical.cash.domain.ports.in.ManageTicketsUseCase.RegisterTicketCommand;
import com.jclinical.cash.domain.ports.in.ManageTicketsUseCase.VoidTicketCommand;
import com.jclinical.cash.domain.ports.out.CashBankAccountValidatorPort;
import com.jclinical.cash.domain.ports.out.CashBankAccountValidatorPort.BankAccountSnapshot;
import com.jclinical.cash.domain.ports.out.CashPatientValidatorPort;
import com.jclinical.cash.domain.ports.out.CashQuotationValidatorPort;
import com.jclinical.cash.domain.ports.out.CashQuotationValidatorPort.QuotationSnapshot;
import com.jclinical.cash.domain.ports.out.CashSessionRepositoryPort;
import com.jclinical.cash.domain.ports.out.CashStaffValidatorPort;
import com.jclinical.cash.domain.ports.out.CashStaffValidatorPort.StaffSnapshot;
import com.jclinical.cash.domain.ports.out.TicketRepositoryPort;
import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.core.events.PaymentRegisteredEvent;
import com.jclinical.core.events.TicketVoidedEvent;
import com.jclinical.core.security.ClinicAccessDeniedException;
import com.jclinical.core.security.StaffPermission;
import com.jclinical.core.security.StaffPermissionCheckerPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TicketServiceTest {

    @Mock private TicketRepositoryPort ticketRepository;
    @Mock private CashSessionRepositoryPort cashSessionRepository;
    @Mock private CashPatientValidatorPort patientValidator;
    @Mock private CashQuotationValidatorPort quotationValidator;
    @Mock private CashStaffValidatorPort staffValidator;
    @Mock private CashBankAccountValidatorPort bankAccountValidator;
    @Mock private DomainEventPublisherPort eventPublisher;
    @Mock private StaffPermissionCheckerPort permissionChecker;

    private TicketService service;

    private final UUID clinicId = UUID.randomUUID();
    private final UUID actingUserId = UUID.randomUUID();
    private final UUID patientId = UUID.randomUUID();
    private final UUID staffId = UUID.randomUUID();
    private final UUID sessionId = UUID.randomUUID();
    private final UUID bankAccountId = UUID.randomUUID();
    private final UUID quotationId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        service = new TicketService(ticketRepository, cashSessionRepository, patientValidator,
                quotationValidator, staffValidator, bankAccountValidator, eventPublisher, permissionChecker);
    }

    @Test
    void createPendingTicketCreatesUnpaidManualChargeWithoutCashSession() {
        allowPermission(StaffPermission.CREATE_CHARGES);
        when(patientValidator.existsByIdAndClinicId(patientId, clinicId)).thenReturn(true);
        when(staffValidator.findActiveStaff(staffId, clinicId)).thenReturn(Optional.of(new StaffSnapshot(staffId, "Ana")));
        when(ticketRepository.nextFolio(clinicId)).thenReturn(12);
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Ticket ticket = service.createPendingTicket(actingUserId, clinicId,
                new CreatePendingTicketCommand(patientId, null, "Consulta", staffId,
                        new BigDecimal("400.00"), "consultation-123"));

        assertEquals(TicketStatus.ACTIVE, ticket.getStatus());
        assertEquals(new BigDecimal("400.00"), ticket.getTotalAmount());
        assertEquals("MANUAL", ticket.getSource().name());
        assertEquals("consultation-123", ticket.getIdempotencyKey());
        assertEquals(null, ticket.getCashSessionId());
        assertFalse(ticket.isFullyPaid());
        verify(eventPublisher, never()).publish(eq(DomainEventRoutingKeys.PAYMENT_REGISTERED), any());
    }

    @Test
    void collectPendingTicketRecordsPartialPaymentAndCreatesRemainder() {
        allowPermission(StaffPermission.CREATE_CHARGES);
        UUID ticketId = UUID.randomUUID();
        CashSession session = CashSession.builder().id(sessionId).clinicId(clinicId).status(CashSessionStatus.OPEN).build();
        Ticket pending = Ticket.builder().id(ticketId).clinicId(clinicId).patientId(patientId).createdByStaffId(staffId)
                .idempotencyKey("consulta-1").folio(12).totalAmount(new BigDecimal("400.00"))
                .concept("Consulta").status(TicketStatus.ACTIVE).fullyPaid(false).paymentLines(new java.util.ArrayList<>()).build();
        when(cashSessionRepository.findOpenByClinicIdForUpdate(clinicId)).thenReturn(Optional.of(session));
        when(ticketRepository.findPendingByIdAndClinicIdForUpdate(ticketId, clinicId)).thenReturn(Optional.of(pending));
        when(staffValidator.findActiveStaff(staffId, clinicId)).thenReturn(Optional.of(new StaffSnapshot(staffId, "Ana")));
        when(ticketRepository.nextFolio(clinicId)).thenReturn(13);
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Ticket collected = service.collectPendingTicket(actingUserId, ticketId, clinicId,
                new CollectPendingTicketCommand(staffId, List.of(cash("125.00"))));

        assertEquals(new BigDecimal("125.00"), collected.getTotalAmount());
        assertEquals(sessionId, collected.getCashSessionId());
        assertEquals(new BigDecimal("125.00"), collected.sumPaymentLines());
        ArgumentCaptor<Ticket> tickets = ArgumentCaptor.forClass(Ticket.class);
        verify(ticketRepository, times(2)).save(tickets.capture());
        Ticket remainder = tickets.getAllValues().get(1);
        assertEquals(new BigDecimal("275.00"), remainder.getTotalAmount());
        assertEquals("consulta-1", remainder.getIdempotencyKey());
        assertEquals(null, remainder.getCashSessionId());
        assertTrue(remainder.getPaymentLines().isEmpty());
        verify(eventPublisher).publish(eq(DomainEventRoutingKeys.PAYMENT_REGISTERED), any());
    }

    // ---------- registerTicket: precondiciones ----------

    @Test
    void registerTicketRejectsUnauthenticatedUser() {
        assertThrows(ClinicAccessDeniedException.class,
                () -> service.registerTicket(null, clinicId, cashCommand("100.00")));

        verifyNoInteractions(ticketRepository, eventPublisher);
    }

    @Test
    void registerTicketRejectsUserWithoutCreateChargesPermission() {
        when(permissionChecker.hasPermission(clinicId, actingUserId, StaffPermission.CREATE_CHARGES)).thenReturn(false);

        assertThrows(ClinicAccessDeniedException.class,
                () -> service.registerTicket(actingUserId, clinicId, cashCommand("100.00")));

        verifyNoInteractions(patientValidator, ticketRepository, eventPublisher);
    }

    @Test
    void registerTicketRejectsPatientOutsideClinic() {
        allowPermission(StaffPermission.CREATE_CHARGES);
        when(patientValidator.existsByIdAndClinicId(patientId, clinicId)).thenReturn(false);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> service.registerTicket(actingUserId, clinicId, cashCommand("100.00")));

        assertEquals("El paciente no existe en esta clínica.", ex.getMessage());
        verify(ticketRepository, never()).save(any());
    }

    @Test
    void registerTicketRequiresResponsibleStaff() {
        allowPermission(StaffPermission.CREATE_CHARGES);
        when(patientValidator.existsByIdAndClinicId(patientId, clinicId)).thenReturn(true);
        RegisterTicketCommand command = command(null, null, List.of(cash("100.00")), null, null, null);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> service.registerTicket(actingUserId, clinicId, command));

        assertEquals("El ticket debe indicar el empleado responsable.", ex.getMessage());
    }

    @Test
    void registerTicketRejectsInactiveResponsibleStaff() {
        allowPermission(StaffPermission.CREATE_CHARGES);
        when(patientValidator.existsByIdAndClinicId(patientId, clinicId)).thenReturn(true);
        when(staffValidator.findActiveStaff(staffId, clinicId)).thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class,
                () -> service.registerTicket(actingUserId, clinicId, cashCommand("100.00")));

        verify(ticketRepository, never()).save(any());
    }

    @Test
    void registerTicketRequiresAnOpenCashSession() {
        givenValidContextUntilStaff();
        when(cashSessionRepository.findOpenByClinicId(clinicId)).thenReturn(Optional.empty());

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> service.registerTicket(actingUserId, clinicId, cashCommand("100.00")));

        assertTrue(ex.getMessage().contains("No hay una caja abierta"));
        verifyNoInteractions(eventPublisher);
    }

    // ---------- registerTicket: lineas de pago ----------

    @Test
    void registerTicketRejectsEmptyPaymentLines() {
        givenValidContext();

        assertThrows(IllegalArgumentException.class, () -> service.registerTicket(actingUserId, clinicId,
                command(staffId, null, List.of(), null, null, null)));
    }

    @Test
    void registerTicketRejectsNullPaymentLines() {
        givenValidContext();

        assertThrows(IllegalArgumentException.class, () -> service.registerTicket(actingUserId, clinicId,
                command(staffId, null, null, null, null, null)));
    }

    @Test
    void registerTicketRejectsNonPositiveLineAmount() {
        givenValidContext();

        assertThrows(IllegalArgumentException.class, () -> service.registerTicket(actingUserId, clinicId,
                command(staffId, null, List.of(cash("0.00")), null, null, null)));
    }

    @Test
    void registerTicketRejectsNullLineAmount() {
        givenValidContext();

        assertThrows(IllegalArgumentException.class, () -> service.registerTicket(actingUserId, clinicId,
                command(staffId, null, List.of(new PaymentLineCommand(PaymentMethod.CASH, null, null, null)),
                        null, null, null)));
    }

    @Test
    void registerTicketRejectsPaymentLineAboveSupportedMaximum() {
        givenValidContext();

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> service.registerTicket(actingUserId, clinicId,
                command(staffId, null, List.of(cash("1000000000000.00")), null, null, null)));

        assertEquals("El monto de cada línea de pago no puede exceder 999999999999.99.", error.getMessage());
        verify(ticketRepository, never()).save(any());
    }

    @Test
    void registerTicketAcceptsPaymentLineAtSupportedMaximum() {
        givenValidContext();
        givenSaveAndFolio(1);

        Ticket saved = service.registerTicket(actingUserId, clinicId,
                command(staffId, null, List.of(cash("999999999999.99")), null, null, null));

        assertEquals(new BigDecimal("999999999999.99"), saved.getTotalAmount());
    }

    @Test
    void registerTicketRejectsPaymentLineWithMoreThanTwoDecimals() {
        givenValidContext();

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> service.registerTicket(actingUserId, clinicId,
                command(staffId, null, List.of(cash("10.501")), null, null, null)));

        assertEquals("El monto de cada línea de pago no puede tener más de dos decimales.", error.getMessage());
        verify(ticketRepository, never()).save(any());
    }

    @Test
    void registerTicketAcceptsTrailingZeroDecimalsAndRejectsMeaningfulThirdDecimal() {
        givenValidContext();
        givenSaveAndFolio(5);

        Ticket saved = service.registerTicket(actingUserId, clinicId,
                command(staffId, null, List.of(cash("10.500")), null, null, null));

        assertEquals(0, new BigDecimal("10.50").compareTo(saved.getTotalAmount()));
        assertThrows(IllegalArgumentException.class, () -> service.registerTicket(actingUserId, clinicId,
                command(staffId, null, List.of(cash("10.501")), null, null, null)));
    }

    @Test
    void registerTicketRejectsTotalPaymentLinesAboveMaximumButAcceptsTheBoundary() {
        givenValidContext();

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> service.registerTicket(actingUserId, clinicId, command(staffId, null,
                        List.of(cash("600000000000.00"), cash("600000000000.00")), null, null, null)));
        assertEquals("El monto total del ticket no puede exceder 999999999999.99.", error.getMessage());

        givenSaveAndFolio(6);
        Ticket saved = service.registerTicket(actingUserId, clinicId, command(staffId, null,
                List.of(cash("499999999999.99"), cash("500000000000.00")), null, null, null));
        assertEquals(new BigDecimal("999999999999.99"), saved.getTotalAmount());
    }

    @Test
    void registerTicketRejectsLineWithoutMethod() {
        givenValidContext();

        assertThrows(IllegalArgumentException.class, () -> service.registerTicket(actingUserId, clinicId,
                command(staffId, null,
                        List.of(new PaymentLineCommand(null, new BigDecimal("10.00"), null, null)),
                        null, null, null)));
    }

    @Test
    void registerTicketRejectsCashLineWithBankAccount() {
        givenValidContext();

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> service.registerTicket(actingUserId, clinicId, command(staffId, null,
                        List.of(new PaymentLineCommand(PaymentMethod.CASH, new BigDecimal("10.00"), null, bankAccountId)),
                        null, null, null)));

        assertEquals("Los pagos en efectivo no deben indicar cuenta bancaria.", ex.getMessage());
    }

    @Test
    void registerTicketRequiresBankAccountForNonCashLine() {
        givenValidContext();

        assertThrows(IllegalArgumentException.class, () -> service.registerTicket(actingUserId, clinicId,
                command(staffId, null, List.of(nonCash(PaymentMethod.CARD, "10.00", null)), null, null, null)));
    }

    @Test
    void registerTicketRejectsUnknownBankAccount() {
        givenValidContext();
        when(bankAccountValidator.findActiveDebitAccount(bankAccountId, clinicId)).thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class, () -> service.registerTicket(actingUserId, clinicId,
                command(staffId, null, List.of(nonCash(PaymentMethod.TRANSFER, "10.00", bankAccountId)),
                        null, null, null)));

        verify(ticketRepository, never()).save(any());
    }

    // ---------- registerTicket: descuentos ----------

    @Test
    void registerTicketRejectsNegativeDiscount() {
        givenValidContext();

        assertThrows(IllegalArgumentException.class, () -> service.registerTicket(actingUserId, clinicId,
                command(staffId, null, List.of(cash("100.00")), new BigDecimal("-1.00"), null, null)));
    }

    @Test
    void registerTicketValidatesDiscountDecimalsAndMaximum() {
        givenValidContext();
        givenSaveAndFolio(7);
        UUID authorizerId = staffId;
        RegisterTicketCommand tooPrecise = command(staffId, null, List.of(cash("1.00")),
                new BigDecimal("10.501"), authorizerId, "Cortesia");
        IllegalArgumentException decimalError = assertThrows(IllegalArgumentException.class,
                () -> service.registerTicket(actingUserId, clinicId, tooPrecise));
        assertEquals("El monto del descuento no puede tener más de dos decimales.", decimalError.getMessage());

        RegisterTicketCommand tooLarge = command(staffId, null, List.of(cash("1.00")),
                new BigDecimal("1000000000000.00"), authorizerId, "Cortesia");
        IllegalArgumentException maximumError = assertThrows(IllegalArgumentException.class,
                () -> service.registerTicket(actingUserId, clinicId, tooLarge));
        assertEquals("El monto del descuento no puede exceder 999999999999.99.", maximumError.getMessage());

        Ticket trailingZeros = service.registerTicket(actingUserId, clinicId,
                command(staffId, null, List.of(cash("1.00")), new BigDecimal("10.500"), authorizerId, "Cortesia"));
        assertEquals(0, new BigDecimal("10.50").compareTo(trailingZeros.getDiscountAmount()));

        Ticket maximumDiscount = service.registerTicket(actingUserId, clinicId,
                command(staffId, null, List.of(cash("1.00")), new BigDecimal("999999999999.99"),
                        authorizerId, "Cortesia"));
        assertEquals(new BigDecimal("999999999999.99"), maximumDiscount.getDiscountAmount());
    }

    @Test
    void registerTicketRequiresReasonForDiscount() {
        givenValidContext();

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> service.registerTicket(actingUserId, clinicId, command(staffId, null,
                        List.of(cash("100.00")), new BigDecimal("10.00"), UUID.randomUUID(), "  ")));

        assertEquals("Todo descuento debe indicar una razon.", ex.getMessage());
    }

    @Test
    void registerTicketRequiresAuthorizerForDiscount() {
        givenValidContext();

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> service.registerTicket(actingUserId, clinicId, command(staffId, null,
                        List.of(cash("100.00")), new BigDecimal("10.00"), null, "Cortesia")));

        assertEquals("Todo descuento debe ser autorizado por un empleado.", ex.getMessage());
    }

    @Test
    void registerTicketRejectsInactiveDiscountAuthorizer() {
        givenValidContext();
        UUID authorizerId = UUID.randomUUID();
        when(staffValidator.findActiveStaff(authorizerId, clinicId)).thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class, () -> service.registerTicket(actingUserId, clinicId,
                command(staffId, null, List.of(cash("100.00")), new BigDecimal("10.00"), authorizerId, "Cortesia")));

        verify(ticketRepository, never()).save(any());
    }

    @Test
    void registerTicketStoresAuthorizedDiscount() {
        givenValidContext();
        UUID authorizerId = UUID.randomUUID();
        when(staffValidator.findActiveStaff(authorizerId, clinicId))
                .thenReturn(Optional.of(new StaffSnapshot(authorizerId, "Dra. Autoriza")));
        givenSaveAndFolio(3);

        Ticket saved = service.registerTicket(actingUserId, clinicId,
                command(staffId, null, List.of(cash("90.00")), new BigDecimal("10.00"), authorizerId, "Cortesia"));

        assertEquals(new BigDecimal("90.00"), saved.getTotalAmount());
        assertEquals(new BigDecimal("10.00"), saved.getDiscountAmount());
        assertEquals(authorizerId, saved.getDiscountAuthorizedByStaffId());
        assertEquals("Cortesia", saved.getDiscountReason());
        assertEquals(new BigDecimal("100.00"), saved.settledAmount());
    }

    // ---------- registerTicket: camino feliz y evento ----------

    @Test
    void registerTicketPersistsCashTicketAndPublishesFullyPaidEvent() {
        givenValidContext();
        givenSaveAndFolio(12);

        Ticket saved = service.registerTicket(actingUserId, clinicId, cashCommand("150.00"));

        assertEquals(TicketStatus.ACTIVE, saved.getStatus());
        assertEquals(12, saved.getFolio());
        assertEquals(sessionId, saved.getCashSessionId());
        assertEquals(clinicId, saved.getClinicId());
        assertEquals(patientId, saved.getPatientId());
        assertEquals(staffId, saved.getCreatedByStaffId());
        assertEquals(new BigDecimal("150.00"), saved.getTotalAmount());
        assertEquals(0, BigDecimal.ZERO.compareTo(saved.getDiscountAmount()));
        assertEquals(1, saved.getPaymentLines().size());
        assertNotNull(saved.getId());
        assertNotNull(saved.getCreatedAt());

        PaymentRegisteredEvent event = capturePublishedEvent();
        assertEquals(clinicId, event.clinicId());
        assertEquals(patientId, event.patientId());
        assertEquals(saved.getId(), event.ticketId());
        assertEquals(sessionId, event.cashSessionId());
        assertEquals(new BigDecimal("150.00"), event.cashAmount());
        assertEquals(0, BigDecimal.ZERO.compareTo(event.nonCashAmount()));
        assertTrue(event.nonCashLines().isEmpty());
        assertTrue(event.fullyPaid());
    }

    @Test
    void registerTicketSplitsCashAndNonCashAmountsInEvent() {
        givenValidContext();
        when(bankAccountValidator.findActiveDebitAccount(bankAccountId, clinicId))
                .thenReturn(Optional.of(new BankAccountSnapshot(bankAccountId, "BBVA")));
        givenSaveAndFolio(1);

        service.registerTicket(actingUserId, clinicId, command(staffId, null,
                List.of(cash("100.00"), new PaymentLineCommand(PaymentMethod.CARD, new BigDecimal("40.00"), "AUTH-9", bankAccountId)),
                null, null, null));

        PaymentRegisteredEvent event = capturePublishedEvent();
        assertEquals(new BigDecimal("100.00"), event.cashAmount());
        assertEquals(new BigDecimal("40.00"), event.nonCashAmount());
        assertEquals(1, event.nonCashLines().size());
        PaymentRegisteredEvent.NonCashPaymentLine line = event.nonCashLines().get(0);
        assertEquals(bankAccountId, line.bankAccountId());
        assertEquals("CARD", line.method());
        assertEquals("AUTH-9", line.reference());
        assertEquals(new BigDecimal("40.00"), line.amount());
    }

    // ---------- registerTicket: cotizaciones ----------

    @Test
    void registerTicketRejectsUnknownQuotation() {
        givenValidContext();
        when(quotationValidator.findQuotation(quotationId, patientId, clinicId)).thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class, () -> service.registerTicket(actingUserId, clinicId,
                command(staffId, quotationId, List.of(cash("100.00")), null, null, null)));

        verify(ticketRepository, never()).save(any());
    }

    @Test
    void registerTicketRejectsQuotationNotAccepted() {
        givenValidContext();
        givenQuotation("500.00", false);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> service.registerTicket(actingUserId, clinicId,
                        command(staffId, quotationId, List.of(cash("100.00")), null, null, null)));

        assertEquals("Solo se pueden registrar cobros contra una cotizacion aceptada.", ex.getMessage());
    }

    @Test
    void registerTicketRejectsAmountAboveQuotationBalance() {
        givenValidContext();
        givenQuotation("500.00", true);
        when(ticketRepository.sumActiveAmountByQuotation(quotationId, clinicId)).thenReturn(new BigDecimal("450.00"));

        assertThrows(IllegalArgumentException.class, () -> service.registerTicket(actingUserId, clinicId,
                command(staffId, quotationId, List.of(cash("100.00")), null, null, null)));

        verify(ticketRepository, never()).save(any());
        verifyNoInteractions(eventPublisher);
    }

    @Test
    void registerTicketMarksPartialPaymentAsAdvance() {
        givenValidContext();
        givenQuotation("500.00", true);
        when(ticketRepository.sumActiveAmountByQuotation(quotationId, clinicId)).thenReturn(BigDecimal.ZERO);
        givenSaveAndFolio(2);

        Ticket saved = service.registerTicket(actingUserId, clinicId,
                command(staffId, quotationId, List.of(cash("200.00")), null, null, null));

        assertFalse(saved.isFullyPaid());
        assertFalse(capturePublishedEvent().fullyPaid());
    }

    @Test
    void registerTicketMarksPaymentThatSettlesTheQuotationAsFullyPaid() {
        givenValidContext();
        givenQuotation("500.00", true);
        when(ticketRepository.sumActiveAmountByQuotation(quotationId, clinicId)).thenReturn(new BigDecimal("300.00"));
        when(ticketRepository.sumActiveCollectedAmountByQuotation(quotationId, clinicId)).thenReturn(new BigDecimal("300.00"));
        givenSaveAndFolio(3);

        service.registerTicket(actingUserId, clinicId,
                command(staffId, quotationId, List.of(cash("200.00")), null, null, null));

        PaymentRegisteredEvent event = capturePublishedEvent();
        assertTrue(event.fullyPaid());
        assertEquals(quotationId, event.quotationId());
    }

    @Test
    void registerTicketCountsDiscountTowardsQuotationSettlement() {
        givenValidContext();
        UUID authorizerId = UUID.randomUUID();
        when(staffValidator.findActiveStaff(authorizerId, clinicId))
                .thenReturn(Optional.of(new StaffSnapshot(authorizerId, "Dra. Autoriza")));
        givenQuotation("500.00", true);
        when(ticketRepository.sumActiveAmountByQuotation(quotationId, clinicId)).thenReturn(new BigDecimal("400.00"));
        when(ticketRepository.sumActiveCollectedAmountByQuotation(quotationId, clinicId)).thenReturn(new BigDecimal("400.00"));
        givenSaveAndFolio(4);

        service.registerTicket(actingUserId, clinicId, command(staffId, quotationId,
                List.of(cash("90.00")), new BigDecimal("10.00"), authorizerId, "Cortesia"));

        assertTrue(capturePublishedEvent().fullyPaid());
    }

    // ---------- consultas ----------

    @Test
    void getTicketReturnsTicketForUserWithCashViewPermission() {
        allowPermission(StaffPermission.VIEW_CASH);
        UUID ticketId = UUID.randomUUID();
        Ticket ticket = ticket(ticketId, TicketStatus.ACTIVE);
        when(ticketRepository.findByIdAndClinicId(ticketId, clinicId)).thenReturn(Optional.of(ticket));

        assertSame(ticket, service.getTicket(actingUserId, ticketId, clinicId));
    }

    @Test
    void getTicketFailsWhenTicketDoesNotExist() {
        allowPermission(StaffPermission.VIEW_CASH);
        UUID ticketId = UUID.randomUUID();
        when(ticketRepository.findByIdAndClinicId(ticketId, clinicId)).thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class, () -> service.getTicket(actingUserId, ticketId, clinicId));
    }

    @Test
    void queriesRequireCashViewPermission() {
        when(permissionChecker.hasPermission(clinicId, actingUserId, StaffPermission.VIEW_CASH)).thenReturn(false);
        UUID id = UUID.randomUUID();
        LocalDateTime now = LocalDateTime.now();

        assertThrows(ClinicAccessDeniedException.class, () -> service.getTicket(actingUserId, id, clinicId));
        assertThrows(ClinicAccessDeniedException.class, () -> service.listBySession(actingUserId, id, clinicId));
        assertThrows(ClinicAccessDeniedException.class,
                () -> service.listByClinicRange(actingUserId, clinicId, now.minusDays(1), now));
        assertThrows(ClinicAccessDeniedException.class, () -> service.listByQuotation(actingUserId, id, clinicId));
        assertThrows(ClinicAccessDeniedException.class, () -> service.listByPatient(actingUserId, id, clinicId));
        assertThrows(ClinicAccessDeniedException.class,
                () -> service.getQuotationBalance(actingUserId, id, patientId, clinicId));

        verifyNoInteractions(ticketRepository, quotationValidator);
    }

    @Test
    void listBySessionQuotationAndPatientDelegateToRepository() {
        allowPermission(StaffPermission.VIEW_CASH);
        List<Ticket> bySession = List.of(ticket(UUID.randomUUID(), TicketStatus.ACTIVE));
        List<Ticket> byQuotation = List.of(ticket(UUID.randomUUID(), TicketStatus.ACTIVE));
        List<Ticket> byPatient = List.of(ticket(UUID.randomUUID(), TicketStatus.VOIDED));
        when(ticketRepository.findByCashSessionId(sessionId, clinicId)).thenReturn(bySession);
        when(ticketRepository.findByQuotationIdAndClinicId(quotationId, clinicId)).thenReturn(byQuotation);
        when(ticketRepository.findByPatientIdAndClinicId(patientId, clinicId)).thenReturn(byPatient);

        assertSame(bySession, service.listBySession(actingUserId, sessionId, clinicId));
        assertSame(byQuotation, service.listByQuotation(actingUserId, quotationId, clinicId));
        assertSame(byPatient, service.listByPatient(actingUserId, patientId, clinicId));
    }

    @Test
    void listByClinicRangeReturnsTicketsWithinRange() {
        allowPermission(StaffPermission.VIEW_CASH);
        LocalDateTime from = LocalDateTime.of(2026, 1, 1, 0, 0);
        LocalDateTime to = LocalDateTime.of(2026, 1, 31, 23, 59);
        List<Ticket> tickets = List.of(ticket(UUID.randomUUID(), TicketStatus.ACTIVE));
        when(ticketRepository.findByClinicIdAndRange(clinicId, from, to)).thenReturn(tickets);

        assertSame(tickets, service.listByClinicRange(actingUserId, clinicId, from, to));
    }

    @Test
    void listByClinicRangeRejectsInvalidRanges() {
        allowPermission(StaffPermission.VIEW_CASH);
        LocalDateTime date = LocalDateTime.of(2026, 1, 1, 0, 0);

        assertThrows(IllegalArgumentException.class,
                () -> service.listByClinicRange(actingUserId, clinicId, null, date));
        assertThrows(IllegalArgumentException.class,
                () -> service.listByClinicRange(actingUserId, clinicId, date, null));
        assertThrows(IllegalArgumentException.class,
                () -> service.listByClinicRange(actingUserId, clinicId, date, date));
        assertThrows(IllegalArgumentException.class,
                () -> service.listByClinicRange(actingUserId, clinicId, date.plusDays(1), date));
        verifyNoInteractions(ticketRepository);
    }

    // ---------- voidTicket ----------

    @Test
    void voidTicketRequiresManageRefundsPermission() {
        when(permissionChecker.hasPermission(clinicId, actingUserId, StaffPermission.MANAGE_REFUNDS)).thenReturn(false);

        assertThrows(ClinicAccessDeniedException.class, () -> service.voidTicket(
                actingUserId, UUID.randomUUID(), clinicId, new VoidTicketCommand(staffId, "Error")));

        verifyNoInteractions(ticketRepository);
    }

    @Test
    void voidTicketFailsWhenTicketDoesNotExist() {
        allowPermission(StaffPermission.MANAGE_REFUNDS);
        UUID ticketId = UUID.randomUUID();
        when(ticketRepository.findByIdAndClinicIdForUpdate(ticketId, clinicId)).thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class, () -> service.voidTicket(
                actingUserId, ticketId, clinicId, new VoidTicketCommand(staffId, "Error")));
    }

    @Test
    void voidTicketRejectsInactiveStaff() {
        allowPermission(StaffPermission.MANAGE_REFUNDS);
        UUID ticketId = UUID.randomUUID();
        givenTicketForVoid(ticket(ticketId, TicketStatus.ACTIVE));
        when(staffValidator.findActiveStaff(staffId, clinicId)).thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class, () -> service.voidTicket(
                actingUserId, ticketId, clinicId, new VoidTicketCommand(staffId, "Error")));

        verify(ticketRepository, never()).save(any());
    }

    @Test
    void voidTicketMarksTicketVoidedAndPersistsIt() {
        allowPermission(StaffPermission.MANAGE_REFUNDS);
        UUID ticketId = UUID.randomUUID();
        Ticket ticket = ticket(ticketId, TicketStatus.ACTIVE);
        givenTicketForVoid(ticket);
        when(staffValidator.findActiveStaff(staffId, clinicId)).thenReturn(Optional.of(new StaffSnapshot(staffId, "Ana")));
        when(ticketRepository.save(ticket)).thenReturn(ticket);

        Ticket voided = service.voidTicket(actingUserId, ticketId, clinicId, new VoidTicketCommand(staffId, "Cobro duplicado"));

        assertEquals(TicketStatus.VOIDED, voided.getStatus());
        assertEquals(staffId, voided.getVoidedByStaffId());
        assertEquals("Cobro duplicado", voided.getVoidReason());
        assertNotNull(voided.getVoidedAt());
    }

    @Test
    void voidTicketUsesTheLockedTicketLookup() {
        allowPermission(StaffPermission.MANAGE_REFUNDS);
        UUID ticketId = UUID.randomUUID();
        Ticket ticket = ticket(ticketId, TicketStatus.ACTIVE);
        ticket.setCashSessionId(sessionId);
        givenTicketForVoid(ticket);
        when(staffValidator.findActiveStaff(staffId, clinicId)).thenReturn(Optional.of(new StaffSnapshot(staffId, "Ana")));
        when(ticketRepository.save(ticket)).thenReturn(ticket);

        service.voidTicket(actingUserId, ticketId, clinicId, new VoidTicketCommand(staffId, "Error"));

        InOrder order = inOrder(ticketRepository, cashSessionRepository);
        order.verify(ticketRepository).findCashSessionIdByIdAndClinicId(ticketId, clinicId);
        order.verify(cashSessionRepository).findByIdAndClinicIdForUpdate(sessionId, clinicId);
        order.verify(ticketRepository).findByIdAndClinicIdForUpdate(ticketId, clinicId);
    }

    @Test
    void voidTicketPublishesDeterministicReversalEventWithOriginalPaymentBreakdown() {
        allowPermission(StaffPermission.MANAGE_REFUNDS);
        UUID ticketId = UUID.randomUUID();
        Ticket ticket = Ticket.builder()
                .id(ticketId)
                .clinicId(clinicId)
                .cashSessionId(sessionId)
                .quotationId(null)
                .totalAmount(new BigDecimal("100.00"))
                .status(TicketStatus.ACTIVE)
                .fullyPaid(false)
                .paymentLines(List.of(
                        PaymentLine.builder().method(PaymentMethod.CASH).amount(new BigDecimal("40.00")).build(),
                        PaymentLine.builder().method(PaymentMethod.CARD).amount(new BigDecimal("60.00"))
                                .bankAccountId(bankAccountId).reference("AUTH-7").build()))
                .build();
        givenTicketForVoid(ticket);
        when(staffValidator.findActiveStaff(staffId, clinicId)).thenReturn(Optional.of(new StaffSnapshot(staffId, "Ana")));
        when(ticketRepository.save(ticket)).thenReturn(ticket);

        service.voidTicket(actingUserId, ticketId, clinicId, new VoidTicketCommand(staffId, "Cobro duplicado"));

        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher).publish(eq("cash.ticket.voided"), payload.capture());
        TicketVoidedEvent event = (TicketVoidedEvent) payload.getValue();
        assertEquals(UUID.nameUUIDFromBytes(("cash-ticket-voided:" + ticketId).getBytes(StandardCharsets.UTF_8)),
                event.eventId());
        assertEquals(clinicId, event.clinicId());
        assertEquals(ticketId, event.ticketId());
        assertEquals(sessionId, event.cashSessionId());
        assertEquals(new BigDecimal("40.00"), event.cashAmount());
        assertEquals(new BigDecimal("60.00"), event.nonCashAmount());
        assertFalse(event.fullyPaid());
        assertEquals(List.of(new PaymentRegisteredEvent.NonCashPaymentLine(
                bankAccountId, new BigDecimal("60.00"), "CARD", "AUTH-7")), event.nonCashLines());
    }

    @Test
    void voidTicketRejectsAlreadyVoidedTicketWithoutSaving() {
        allowPermission(StaffPermission.MANAGE_REFUNDS);
        UUID ticketId = UUID.randomUUID();
        givenTicketForVoid(ticket(ticketId, TicketStatus.VOIDED));
        when(staffValidator.findActiveStaff(staffId, clinicId)).thenReturn(Optional.of(new StaffSnapshot(staffId, "Ana")));

        assertThrows(IllegalStateException.class, () -> service.voidTicket(
                actingUserId, ticketId, clinicId, new VoidTicketCommand(staffId, "Otra vez")));

        verify(ticketRepository, never()).save(any());
    }

    // ---------- getQuotationBalance ----------

    @Test
    void getQuotationBalanceComputesRemainingAmount() {
        allowPermission(StaffPermission.VIEW_CASH);
        givenQuotation("800.00", true);
        when(ticketRepository.sumActiveCollectedAmountByQuotation(quotationId, clinicId)).thenReturn(new BigDecimal("300.00"));

        QuotationBalance balance = service.getQuotationBalance(actingUserId, quotationId, patientId, clinicId);

        assertEquals(quotationId, balance.quotationId());
        assertEquals(new BigDecimal("800.00"), balance.grandTotal());
        assertEquals(new BigDecimal("300.00"), balance.paidAmount());
        assertEquals(new BigDecimal("500.00"), balance.remainingBalance());
    }

    @Test
    void getQuotationBalanceFailsForUnknownQuotation() {
        allowPermission(StaffPermission.VIEW_CASH);
        when(quotationValidator.findQuotation(quotationId, patientId, clinicId)).thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class,
                () -> service.getQuotationBalance(actingUserId, quotationId, patientId, clinicId));
    }

    // ---------- helpers ----------

    private void allowPermission(StaffPermission permission) {
        when(permissionChecker.hasPermission(clinicId, actingUserId, permission)).thenReturn(true);
    }

    private void givenValidContextUntilStaff() {
        allowPermission(StaffPermission.CREATE_CHARGES);
        when(patientValidator.existsByIdAndClinicId(patientId, clinicId)).thenReturn(true);
        when(staffValidator.findActiveStaff(staffId, clinicId)).thenReturn(Optional.of(new StaffSnapshot(staffId, "Ana")));
    }

    private void givenValidContext() {
        givenValidContextUntilStaff();
        when(cashSessionRepository.findOpenByClinicId(clinicId)).thenReturn(Optional.of(CashSession.builder()
                .id(sessionId)
                .clinicId(clinicId)
                .status(CashSessionStatus.OPEN)
                .build()));
    }

    private void givenSaveAndFolio(int folio) {
        when(ticketRepository.nextFolio(clinicId)).thenReturn(folio);
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private void givenTicketForVoid(Ticket ticket) {
        lenient().when(ticketRepository.findCashSessionIdByIdAndClinicId(ticket.getId(), clinicId))
                .thenReturn(Optional.ofNullable(ticket.getCashSessionId()));
        when(ticketRepository.findByIdAndClinicIdForUpdate(ticket.getId(), clinicId)).thenReturn(Optional.of(ticket));
        if (ticket.getCashSessionId() != null) {
            lenient().when(cashSessionRepository.findByIdAndClinicIdForUpdate(ticket.getCashSessionId(), clinicId))
                    .thenReturn(Optional.of(CashSession.builder()
                            .id(ticket.getCashSessionId()).clinicId(clinicId).status(CashSessionStatus.OPEN).build()));
        }
    }

    private void givenQuotation(String grandTotal, boolean accepted) {
        when(quotationValidator.findQuotation(quotationId, patientId, clinicId)).thenReturn(Optional.of(
                new QuotationSnapshot(quotationId, new BigDecimal(grandTotal), accepted, List.of())));
    }

    private PaymentRegisteredEvent capturePublishedEvent() {
        ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher).publish(eq(DomainEventRoutingKeys.PAYMENT_REGISTERED), captor.capture());
        return (PaymentRegisteredEvent) captor.getValue();
    }

    private RegisterTicketCommand cashCommand(String amount) {
        return command(staffId, null, List.of(cash(amount)), null, null, null);
    }

    private RegisterTicketCommand command(UUID createdBy, UUID quotation, List<PaymentLineCommand> lines,
                                          BigDecimal discount, UUID discountAuthorizer, String discountReason) {
        return new RegisterTicketCommand(patientId, quotation, "Consulta", createdBy, lines,
                discount, discountAuthorizer, discountReason);
    }

    private PaymentLineCommand cash(String amount) {
        return new PaymentLineCommand(PaymentMethod.CASH, new BigDecimal(amount), null, null);
    }

    private PaymentLineCommand nonCash(PaymentMethod method, String amount, UUID bankAccount) {
        return new PaymentLineCommand(method, new BigDecimal(amount), null, bankAccount);
    }

    private Ticket ticket(UUID id, TicketStatus status) {
        return Ticket.builder()
                .id(id)
                .clinicId(clinicId)
                .totalAmount(new BigDecimal("100.00"))
                .status(status)
                .build();
    }
}
