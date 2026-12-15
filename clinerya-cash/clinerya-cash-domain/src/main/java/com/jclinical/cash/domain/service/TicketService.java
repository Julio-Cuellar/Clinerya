package com.jclinical.cash.domain.service;

import com.jclinical.cash.domain.model.CashSession;
import com.jclinical.cash.domain.model.PaymentLine;
import com.jclinical.cash.domain.model.PaymentMethod;
import com.jclinical.cash.domain.model.Ticket;
import com.jclinical.cash.domain.model.TicketStatus;
import com.jclinical.cash.domain.ports.in.ManageTicketsUseCase;
import com.jclinical.cash.domain.ports.in.ManageTicketsUseCase.CollectPendingTicketCommand;
import com.jclinical.cash.domain.ports.in.ManageTicketsUseCase.CreatePendingTicketCommand;
import com.jclinical.cash.domain.ports.out.CashBankAccountValidatorPort;
import com.jclinical.cash.domain.ports.out.CashPatientValidatorPort;
import com.jclinical.cash.domain.ports.out.CashQuotationValidatorPort;
import com.jclinical.cash.domain.ports.out.CashQuotationValidatorPort.QuotationSnapshot;
import com.jclinical.cash.domain.ports.out.CashSessionRepositoryPort;
import com.jclinical.cash.domain.ports.out.CashStaffValidatorPort;
import com.jclinical.cash.domain.ports.out.TicketRepositoryPort;
import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.core.events.PaymentRegisteredEvent;
import com.jclinical.core.events.TicketVoidedEvent;
import com.jclinical.core.security.ClinicAccessDeniedException;
import com.jclinical.core.security.StaffPermission;
import com.jclinical.core.security.StaffPermissionCheckerPort;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

public class TicketService implements ManageTicketsUseCase {

    private static final BigDecimal MAX_TICKET_AMOUNT = new BigDecimal("999999999999.99");

    private final TicketRepositoryPort ticketRepository;
    private final CashSessionRepositoryPort cashSessionRepository;
    private final CashPatientValidatorPort patientValidator;
    private final CashQuotationValidatorPort quotationValidator;
    private final CashStaffValidatorPort staffValidator;
    private final CashBankAccountValidatorPort bankAccountValidator;
    private final DomainEventPublisherPort eventPublisher;
    private final StaffPermissionCheckerPort permissionChecker;

    public TicketService(
            TicketRepositoryPort ticketRepository,
            CashSessionRepositoryPort cashSessionRepository,
            CashPatientValidatorPort patientValidator,
            CashQuotationValidatorPort quotationValidator,
            CashStaffValidatorPort staffValidator,
            CashBankAccountValidatorPort bankAccountValidator,
            DomainEventPublisherPort eventPublisher,
            StaffPermissionCheckerPort permissionChecker) {
        this.ticketRepository = ticketRepository;
        this.cashSessionRepository = cashSessionRepository;
        this.patientValidator = patientValidator;
        this.quotationValidator = quotationValidator;
        this.staffValidator = staffValidator;
        this.bankAccountValidator = bankAccountValidator;
        this.eventPublisher = eventPublisher;
        this.permissionChecker = permissionChecker;
    }

    @Override
    public Ticket registerTicket(UUID actingUserId, UUID clinicId, RegisterTicketCommand command) {
        requirePermission(clinicId, actingUserId, StaffPermission.CREATE_CHARGES,
                "No tienes permiso para registrar cobros en esta clínica.");
        if (!patientValidator.existsByIdAndClinicId(command.patientId(), clinicId)) {
            throw new IllegalArgumentException("El paciente no existe en esta clínica.");
        }

        if (command.createdByStaffId() == null) {
            throw new IllegalArgumentException("El ticket debe indicar el empleado responsable.");
        }

        staffValidator.findActiveStaff(command.createdByStaffId(), clinicId)
                .orElseThrow(() -> new IllegalArgumentException("El empleado indicado no existe o no esta activo en esta clínica."));

        CashSession session = cashSessionRepository.findOpenByClinicId(clinicId)
                .orElseThrow(() -> new IllegalStateException("No hay una caja abierta. Abre un turno antes de registrar cobros."));

        validatePaymentLines(command.paymentLines(), clinicId, false);

        BigDecimal totalAmount = command.paymentLines().stream()
                .map(PaymentLineCommand::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        if (totalAmount.compareTo(MAX_TICKET_AMOUNT) > 0) {
            throw new IllegalArgumentException("El monto total del ticket no puede exceder 999999999999.99.");
        }

        BigDecimal discountAmount = command.discountAmount() != null ? command.discountAmount() : BigDecimal.ZERO;
        if (discountAmount.signum() < 0) {
            throw new IllegalArgumentException("El monto del descuento no puede ser negativo.");
        }
        if (discountAmount.stripTrailingZeros().scale() > 2) {
            throw new IllegalArgumentException("El monto del descuento no puede tener más de dos decimales.");
        }
        if (discountAmount.compareTo(MAX_TICKET_AMOUNT) > 0) {
            throw new IllegalArgumentException("El monto del descuento no puede exceder 999999999999.99.");
        }
        if (discountAmount.signum() > 0) {
            if (command.discountReason() == null || command.discountReason().isBlank()) {
                throw new IllegalArgumentException("Todo descuento debe indicar una razon.");
            }
            if (command.discountAuthorizedByStaffId() == null) {
                throw new IllegalArgumentException("Todo descuento debe ser autorizado por un empleado.");
            }
            staffValidator.findActiveStaff(command.discountAuthorizedByStaffId(), clinicId)
                    .orElseThrow(() -> new IllegalArgumentException(
                            "El empleado que autoriza el descuento no existe o no esta activo en esta clínica."));
        }

        BigDecimal settledAmount = totalAmount.add(discountAmount);
        boolean fullyPaid = true;

        if (command.quotationId() != null) {
            QuotationSnapshot snapshot = quotationValidator.findQuotation(command.quotationId(), command.patientId(), clinicId)
                    .orElseThrow(() -> new IllegalArgumentException(
                            "La cotizacion indicada no existe o no pertenece a este paciente."));

            if (!snapshot.accepted()) {
                throw new IllegalArgumentException("Solo se pueden registrar cobros contra una cotizacion aceptada.");
            }

            BigDecimal alreadySettled = ticketRepository.sumActiveAmountByQuotation(command.quotationId(), clinicId);
            BigDecimal remainingBalance = snapshot.grandTotal().subtract(alreadySettled);

            if (settledAmount.compareTo(remainingBalance) > 0) {
                throw new IllegalArgumentException(
                        "El monto del ticket ($" + settledAmount + ") excede el saldo pendiente de la cotizacion ($" + remainingBalance + ").");
            }

            // Si tras este ticket ya no queda saldo pendiente de la cotizacion, el ingreso se
            // reconoce por completo; si aun queda saldo, este cobro se registra como anticipo.
            BigDecimal alreadyCollected = safeAmount(ticketRepository.sumActiveCollectedAmountByQuotation(command.quotationId(), clinicId));
            fullyPaid = alreadyCollected.add(settledAmount).compareTo(snapshot.grandTotal()) >= 0;
        }

        Integer folio = ticketRepository.nextFolio(clinicId);

        List<PaymentLine> paymentLines = command.paymentLines().stream()
                .map(lineCommand -> PaymentLine.builder()
                        .id(UUID.randomUUID())
                        .method(lineCommand.method())
                        .amount(lineCommand.amount())
                        .reference(lineCommand.reference())
                        .bankAccountId(lineCommand.bankAccountId())
                        .build())
                .toList();

        Ticket ticket = Ticket.builder()
                .id(UUID.randomUUID())
                .clinicId(clinicId)
                .cashSessionId(session.getId())
                .patientId(command.patientId())
                .quotationId(command.quotationId())
                .folio(folio)
                .totalAmount(totalAmount)
                .concept(command.concept())
                .createdByStaffId(command.createdByStaffId())
                .createdAt(LocalDateTime.now())
                .status(TicketStatus.ACTIVE)
                .discountAmount(discountAmount)
                .fullyPaid(fullyPaid)
                .discountAuthorizedByStaffId(command.discountAuthorizedByStaffId())
                .discountReason(command.discountReason())
                .paymentLines(new java.util.ArrayList<>(paymentLines))
                .build();

        Ticket saved = ticketRepository.save(ticket);

        BigDecimal cashAmount = paymentLines.stream()
                .filter(line -> line.getMethod() == PaymentMethod.CASH)
                .map(PaymentLine::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal nonCashAmount = totalAmount.subtract(cashAmount);
        List<PaymentRegisteredEvent.NonCashPaymentLine> nonCashLines = paymentLines.stream()
                .filter(line -> line.getMethod() != PaymentMethod.CASH)
                .map(line -> new PaymentRegisteredEvent.NonCashPaymentLine(
                        line.getBankAccountId(),
                        line.getAmount(),
                        line.getMethod().name(),
                        line.getReference()
                ))
                .toList();

        eventPublisher.publish(DomainEventRoutingKeys.PAYMENT_REGISTERED, new PaymentRegisteredEvent(
                UUID.randomUUID(),
                clinicId,
                command.patientId(),
                saved.getId(),
                session.getId(),
                command.quotationId(),
                cashAmount,
                nonCashAmount,
                nonCashLines,
                fullyPaid,
                LocalDateTime.now()
        ));

        return saved;
    }

    @Override
    public Ticket createPendingTicket(UUID actingUserId, UUID clinicId, CreatePendingTicketCommand command) {
        requirePermission(clinicId, actingUserId, StaffPermission.CREATE_CHARGES,
                "No tienes permiso para registrar cargos en esta clinica.");
        if (command == null || command.patientId() == null || command.createdByStaffId() == null
                || command.amount() == null || command.amount().signum() <= 0) {
            throw new IllegalArgumentException("El cargo pendiente debe indicar paciente, responsable e importe mayor a cero.");
        }
        validateMoneyPrecision(command.amount());
        String idempotencyKey = normalizeIdempotencyKey(command.idempotencyKey());
        if (idempotencyKey != null) {
            Ticket existing = ticketRepository.findByClinicIdAndIdempotencyKey(clinicId, idempotencyKey).orElse(null);
            if (existing != null) {
                boolean sameRequest = existing.getPatientId().equals(command.patientId())
                        && java.util.Objects.equals(existing.getQuotationId(), command.quotationId())
                        && java.util.Objects.equals(existing.getConcept(), normalizeConcept(command.concept()))
                        && existing.getTotalAmount().compareTo(command.amount()) <= 0;
                if (!sameRequest) {
                    throw new IllegalArgumentException("La clave de idempotencia ya se utilizo para otro cargo.");
                }
                return existing;
            }
        }
        if (!patientValidator.existsByIdAndClinicId(command.patientId(), clinicId)) {
            throw new IllegalArgumentException("El paciente no existe en esta clinica.");
        }
        staffValidator.findActiveStaff(command.createdByStaffId(), clinicId)
                .orElseThrow(() -> new IllegalArgumentException("El empleado indicado no existe o no esta activo en esta clinica."));

        if (command.quotationId() != null) {
            QuotationSnapshot snapshot = quotationValidator.findQuotation(command.quotationId(), command.patientId(), clinicId)
                    .orElseThrow(() -> new IllegalArgumentException(
                            "La cotizacion indicada no existe o no pertenece a este paciente."));
            if (!snapshot.accepted()) {
                throw new IllegalArgumentException("Solo se pueden crear cargos contra una cotizacion aceptada.");
            }
            BigDecimal remainingBalance = snapshot.grandTotal()
                    .subtract(ticketRepository.sumActiveAmountByQuotation(command.quotationId(), clinicId));
            if (command.amount().compareTo(remainingBalance) > 0) {
                throw new IllegalArgumentException("El importe del cargo excede el saldo disponible de la cotizacion.");
            }
        }

        Ticket pending = Ticket.builder()
                .id(UUID.randomUUID())
                .clinicId(clinicId)
                .cashSessionId(null)
                .patientId(command.patientId())
                .quotationId(command.quotationId())
                .folio(ticketRepository.nextFolio(clinicId))
                .totalAmount(command.amount())
                .concept(normalizeConcept(command.concept()))
                .createdByStaffId(command.createdByStaffId())
                .idempotencyKey(idempotencyKey)
                .createdAt(LocalDateTime.now())
                .status(TicketStatus.ACTIVE)
                .discountAmount(BigDecimal.ZERO)
                .fullyPaid(false)
                .paymentLines(new java.util.ArrayList<>())
                .build();
        return ticketRepository.save(pending);
    }

    @Override
    public List<Ticket> listPendingTickets(UUID actingUserId, UUID clinicId) {
        requireCashRead(clinicId, actingUserId);
        return ticketRepository.findPendingByClinicId(clinicId);
    }

    @Override
    public Ticket collectPendingTicket(
            UUID actingUserId,
            UUID ticketId,
            UUID clinicId,
            CollectPendingTicketCommand command) {
        requirePermission(clinicId, actingUserId, StaffPermission.CREATE_CHARGES,
                "No tienes permiso para registrar cobros en esta clinica.");
        if (command == null || command.staffId() == null) {
            throw new IllegalArgumentException("Selecciona quien registra el cobro.");
        }
        CashSession session = cashSessionRepository.findOpenByClinicIdForUpdate(clinicId)
                .orElseThrow(() -> new IllegalStateException("No hay una caja abierta. Abre un turno antes de cobrar."));
        Ticket ticket = ticketRepository.findPendingByIdAndClinicIdForUpdate(ticketId, clinicId)
                .orElseThrow(() -> new IllegalArgumentException("El cargo pendiente no existe o ya fue cobrado."));
        if (ticket.getPaymentLines() != null && !ticket.getPaymentLines().isEmpty()) {
            throw new IllegalStateException("El cargo ya tiene pagos registrados.");
        }
        staffValidator.findActiveStaff(command.staffId(), clinicId)
                .orElseThrow(() -> new IllegalArgumentException("El empleado indicado no existe o no esta activo en esta clinica."));
        validatePaymentLines(command.paymentLines(), clinicId, true);
        BigDecimal collectedAmount = command.paymentLines().stream()
                .map(PaymentLineCommand::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        if (collectedAmount.signum() <= 0 || collectedAmount.compareTo(ticket.getTotalAmount()) > 0) {
            throw new IllegalArgumentException("La suma de los pagos debe ser mayor a cero y no exceder el saldo pendiente.");
        }

        BigDecimal remainingAmount = ticket.getTotalAmount().subtract(collectedAmount);
        boolean chargeSettled = remainingAmount.signum() == 0;
        boolean quotationSettled = chargeSettled;
        if (ticket.getQuotationId() != null) {
            QuotationSnapshot quotation = quotationValidator.findQuotation(ticket.getQuotationId(), ticket.getPatientId(), clinicId)
                    .orElseThrow(() -> new IllegalArgumentException("La cotizacion asociada ya no esta disponible."));
            BigDecimal alreadyCollected = safeAmount(
                    ticketRepository.sumActiveCollectedAmountByQuotation(ticket.getQuotationId(), clinicId));
            quotationSettled = alreadyCollected.add(collectedAmount).compareTo(quotation.grandTotal()) >= 0;
        }

        List<PaymentLine> paymentLines = command.paymentLines().stream()
                .map(line -> PaymentLine.builder()
                        .id(UUID.randomUUID())
                        .method(line.method())
                        .amount(line.amount())
                        .reference(line.reference())
                        .bankAccountId(line.bankAccountId())
                        .build())
                .toList();
        String idempotencyKey = ticket.getIdempotencyKey();
        ticket.setTotalAmount(collectedAmount);
        ticket.setCashSessionId(session.getId());
        ticket.setFullyPaid(quotationSettled);
        ticket.setPaymentLines(new java.util.ArrayList<>(paymentLines));
        if (!chargeSettled) {
            ticket.setIdempotencyKey(null);
        }
        Ticket saved = ticketRepository.save(ticket);

        if (!chargeSettled) {
            Ticket remainder = Ticket.builder()
                    .id(UUID.randomUUID())
                    .clinicId(clinicId)
                    .source(saved.getSource())
                    .sourceRef(saved.getSourceRef())
                    .cashSessionId(null)
                    .patientId(saved.getPatientId())
                    .quotationId(saved.getQuotationId())
                    .folio(ticketRepository.nextFolio(clinicId))
                    .totalAmount(remainingAmount)
                    .concept(saved.getConcept())
                    .createdByStaffId(saved.getCreatedByStaffId())
                    .idempotencyKey(idempotencyKey)
                    .createdAt(LocalDateTime.now())
                    .status(TicketStatus.ACTIVE)
                    .discountAmount(BigDecimal.ZERO)
                    .fullyPaid(false)
                    .paymentLines(new java.util.ArrayList<>())
                    .build();
            ticketRepository.save(remainder);
        }

        BigDecimal cashAmount = paymentLines.stream()
                .filter(line -> line.getMethod() == PaymentMethod.CASH)
                .map(PaymentLine::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal nonCashAmount = collectedAmount.subtract(cashAmount);
        List<PaymentRegisteredEvent.NonCashPaymentLine> nonCashLines = paymentLines.stream()
                .filter(line -> line.getMethod() != PaymentMethod.CASH)
                .map(line -> new PaymentRegisteredEvent.NonCashPaymentLine(
                        line.getBankAccountId(), line.getAmount(), line.getMethod().name(), line.getReference()))
                .toList();
        eventPublisher.publish(DomainEventRoutingKeys.PAYMENT_REGISTERED, new PaymentRegisteredEvent(
                UUID.randomUUID(), clinicId, saved.getPatientId(), saved.getId(), session.getId(), saved.getQuotationId(),
                cashAmount, nonCashAmount, nonCashLines, quotationSettled, LocalDateTime.now()));
        return saved;
    }

    @Override
    public Ticket getTicket(UUID actingUserId, UUID ticketId, UUID clinicId) {
        requireCashRead(clinicId, actingUserId);
        return ticketRepository.findByIdAndClinicId(ticketId, clinicId)
                .orElseThrow(() -> new IllegalArgumentException("El ticket no existe en esta clínica."));
    }

    @Override
    public List<Ticket> listBySession(UUID actingUserId, UUID cashSessionId, UUID clinicId) {
        requireCashRead(clinicId, actingUserId);
        return ticketRepository.findByCashSessionId(cashSessionId, clinicId);
    }

    @Override
    public List<Ticket> listByClinicRange(UUID actingUserId, UUID clinicId, LocalDateTime from, LocalDateTime to) {
        requireCashRead(clinicId, actingUserId);
        if (from == null || to == null || !from.isBefore(to)) {
            throw new IllegalArgumentException("El rango de fechas es invalido.");
        }
        return ticketRepository.findByClinicIdAndRange(clinicId, from, to);
    }

    @Override
    public List<Ticket> listByQuotation(UUID actingUserId, UUID quotationId, UUID clinicId) {
        requireCashRead(clinicId, actingUserId);
        return ticketRepository.findByQuotationIdAndClinicId(quotationId, clinicId);
    }

    @Override
    public List<Ticket> listByPatient(UUID actingUserId, UUID patientId, UUID clinicId) {
        requireCashRead(clinicId, actingUserId);
        return ticketRepository.findByPatientIdAndClinicId(patientId, clinicId);
    }

    @Override
    public Ticket voidTicket(UUID actingUserId, UUID ticketId, UUID clinicId, VoidTicketCommand command) {
        requirePermission(clinicId, actingUserId, StaffPermission.MANAGE_REFUNDS,
                "No tienes permiso para cancelar cobros en esta clínica.");
        ticketRepository.findCashSessionIdByIdAndClinicId(ticketId, clinicId)
                .ifPresent(sessionId -> cashSessionRepository.findByIdAndClinicIdForUpdate(sessionId, clinicId));
        Ticket ticket = ticketRepository.findByIdAndClinicIdForUpdate(ticketId, clinicId)
                .orElseThrow(() -> new IllegalArgumentException("El ticket no existe en esta clínica."));

        staffValidator.findActiveStaff(command.staffId(), clinicId)
                .orElseThrow(() -> new IllegalArgumentException("El empleado indicado no existe o no esta activo en esta clínica."));

        ticket.voidTicket(command.staffId(), command.reason());
        Ticket saved = ticketRepository.save(ticket);

        List<PaymentLine> paymentLines = saved.getPaymentLines() == null ? List.of() : saved.getPaymentLines();
        BigDecimal cashAmount = paymentLines.stream()
                .filter(line -> line.getMethod() == PaymentMethod.CASH)
                .map(PaymentLine::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        List<PaymentRegisteredEvent.NonCashPaymentLine> nonCashLines = paymentLines.stream()
                .filter(line -> line.getMethod() != PaymentMethod.CASH)
                .map(line -> new PaymentRegisteredEvent.NonCashPaymentLine(
                        line.getBankAccountId(), line.getAmount(), line.getMethod().name(), line.getReference()))
                .toList();
        BigDecimal nonCashAmount = nonCashLines.stream()
                .map(PaymentRegisteredEvent.NonCashPaymentLine::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        eventPublisher.publish(DomainEventRoutingKeys.TICKET_VOIDED, new TicketVoidedEvent(
                UUID.nameUUIDFromBytes(("cash-ticket-voided:" + saved.getId()).getBytes(StandardCharsets.UTF_8)),
                saved.getClinicId(),
                saved.getId(),
                saved.getCashSessionId(),
                cashAmount,
                nonCashAmount,
                nonCashLines,
                saved.isFullyPaid(),
                LocalDateTime.now()
        ));
        return saved;
    }

    @Override
    public QuotationBalance getQuotationBalance(UUID actingUserId, UUID quotationId, UUID patientId, UUID clinicId) {
        requireCashRead(clinicId, actingUserId);
        QuotationSnapshot snapshot = quotationValidator.findQuotation(quotationId, patientId, clinicId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "La cotizacion indicada no existe o no pertenece a este paciente."));

        BigDecimal paidAmount = safeAmount(ticketRepository.sumActiveCollectedAmountByQuotation(quotationId, clinicId));
        BigDecimal remainingBalance = snapshot.grandTotal().subtract(paidAmount);

        return new QuotationBalance(quotationId, snapshot.grandTotal(), paidAmount, remainingBalance);
    }

    private void requireCashRead(UUID clinicId, UUID actingUserId) {
        requirePermission(clinicId, actingUserId, StaffPermission.VIEW_CASH,
                "No tienes permiso para consultar la caja de esta clínica.");
    }

    private void requirePermission(UUID clinicId, UUID actingUserId, StaffPermission permission, String deniedMessage) {
        if (actingUserId == null) {
            throw new ClinicAccessDeniedException("Usuario no autenticado.");
        }
        if (!permissionChecker.hasPermission(clinicId, actingUserId, permission)) {
            throw new ClinicAccessDeniedException(deniedMessage);
        }
    }

    private void validatePaymentLines(List<PaymentLineCommand> paymentLines, UUID clinicId, boolean allowCodi) {
        if (paymentLines == null || paymentLines.isEmpty()) {
            throw new IllegalArgumentException("El ticket debe incluir al menos una línea de pago.");
        }

        for (PaymentLineCommand lineCommand : paymentLines) {
            if (lineCommand.amount() == null || lineCommand.amount().signum() <= 0) {
                throw new IllegalArgumentException("El monto de cada línea de pago debe ser mayor a cero.");
            }
            if (lineCommand.amount().stripTrailingZeros().scale() > 2) {
                throw new IllegalArgumentException("El monto de cada línea de pago no puede tener más de dos decimales.");
            }
            if (lineCommand.amount().compareTo(MAX_TICKET_AMOUNT) > 0) {
                throw new IllegalArgumentException("El monto de cada línea de pago no puede exceder 999999999999.99.");
            }
            validateMoneyPrecision(lineCommand.amount());
            if (lineCommand.method() == null) {
                throw new IllegalArgumentException("Cada línea de pago debe indicar una forma de pago.");
            }
            if (lineCommand.method() == PaymentMethod.CODI && !allowCodi) {
                throw new IllegalArgumentException("CODI solo se puede registrar al cobrar un cargo pendiente verificado.");
            }
            if (lineCommand.method() == PaymentMethod.CODI
                    && (lineCommand.reference() == null || lineCommand.reference().isBlank())) {
                throw new IllegalArgumentException("El pago CODI debe incluir la referencia de la operacion confirmada.");
            }
            if (lineCommand.method() == PaymentMethod.CASH) {
                if (lineCommand.bankAccountId() != null) {
                    throw new IllegalArgumentException("Los pagos en efectivo no deben indicar cuenta bancaria.");
                }
            } else {
                if (lineCommand.bankAccountId() == null) {
                    throw new IllegalArgumentException("Selecciona la cuenta bancaria destino para cada pago no efectivo.");
                }
                bankAccountValidator.findActiveDebitAccount(lineCommand.bankAccountId(), clinicId)
                        .orElseThrow(() -> new IllegalArgumentException(
                                "La cuenta bancaria destino no existe, no esta activa o no admite pagos de pacientes."));
            }
        }
    }

    private String normalizeIdempotencyKey(String key) {
        if (key == null || key.isBlank()) return null;
        String normalized = key.trim();
        if (normalized.length() > 128) {
            throw new IllegalArgumentException("La clave de idempotencia no puede exceder 128 caracteres.");
        }
        return normalized;
    }

    private String normalizeConcept(String concept) {
        if (concept == null || concept.isBlank()) return null;
        String normalized = concept.trim();
        return normalized.length() > 255 ? normalized.substring(0, 255) : normalized;
    }

    private BigDecimal safeAmount(BigDecimal amount) {
        return amount != null ? amount : BigDecimal.ZERO;
    }

    private void validateMoneyPrecision(BigDecimal amount) {
        if (amount.stripTrailingZeros().scale() > 2) {
            throw new IllegalArgumentException("Los importes no pueden tener mas de dos decimales.");
        }
    }
}
