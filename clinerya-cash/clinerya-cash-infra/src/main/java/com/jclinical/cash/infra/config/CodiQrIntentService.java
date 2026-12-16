package com.jclinical.cash.infra.config;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.cash.domain.model.PaymentMethod;
import com.jclinical.cash.domain.model.Ticket;
import com.jclinical.cash.domain.model.TicketPaymentStatus;
import com.jclinical.cash.domain.model.TicketStatus;
import com.jclinical.cash.domain.ports.in.ManageTicketsUseCase;
import com.jclinical.cash.domain.ports.in.ManageTicketsUseCase.CollectPendingTicketCommand;
import com.jclinical.cash.domain.ports.in.ManageTicketsUseCase.PaymentLineCommand;
import com.jclinical.cash.domain.ports.out.CashBankAccountValidatorPort;
import com.jclinical.cash.domain.ports.out.CashSessionRepositoryPort;
import com.jclinical.cash.domain.ports.out.CashStaffValidatorPort;
import com.jclinical.cash.infra.adapters.in.web.CodiTicketResponseMapper;
import com.jclinical.cash.infra.adapters.in.web.dto.CodiQrAttemptResponse;
import com.jclinical.cash.infra.adapters.in.web.dto.CodiQrResponse;
import com.jclinical.cash.infra.adapters.out.persistence.CodiQrIntentEntity;
import com.jclinical.cash.infra.adapters.out.persistence.SpringDataCodiQrIntentRepository;
import com.jclinical.cash.infra.adapters.out.persistence.SpringDataTicketRepository;
import com.jclinical.cash.infra.adapters.out.persistence.TicketEntity;
import com.jclinical.core.security.StaffPermission;
import com.jclinical.core.security.StaffPermissionCheckerPort;
import com.jclinical.payments.domain.codi.PeyCodiQrPort;
import com.jclinical.payments.domain.codi.PeyCodiQrPort.PaidTransaction;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class CodiQrIntentService {

    private static final int QR_EXPIRATION_SECONDS = 360;
    private static final String ISSUED = "ISSUED";
    private static final String PAID = "PAID";
    private static final String REVIEW_REQUIRED = "REVIEW_REQUIRED";
    private static final String EXPIRED = "EXPIRED";
    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {};

    private final ManageTicketsUseCase ticketsUseCase;
    private final SpringDataTicketRepository ticketRepository;
    private final SpringDataCodiQrIntentRepository intentRepository;
    private final PeyCodiQrPort peyCodiQrPort;
    private final CashStaffValidatorPort staffValidator;
    private final CashBankAccountValidatorPort bankAccountValidator;
    private final CashSessionRepositoryPort cashSessionRepository;
    private final StaffPermissionCheckerPort permissionChecker;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;

    @Transactional
    public CodiQrResponse createQr(UUID actingUserId, UUID clinicId, UUID ticketId, UUID staffId, UUID bankAccountId,
                                   BigDecimal requestedAmount) {
        requirePermission(clinicId, actingUserId, StaffPermission.MANAGE_CODI_PAYMENTS,
                "Los pagos con CoDi están disponibles a partir del plan Pro.");
        requirePermission(clinicId, actingUserId, StaffPermission.CREATE_CHARGES,
                "No tienes permiso para crear cobros en esta clínica.");
        requirePermission(clinicId, actingUserId, StaffPermission.VIEW_CASH,
                "No tienes permiso para consultar la caja de esta clínica.");
        if (staffId == null || bankAccountId == null) {
            throw new IllegalArgumentException("Selecciona quién cobra y la cuenta bancaria para el pago CoDi.");
        }
        cashSessionRepository.findOpenByClinicId(clinicId)
                .orElseThrow(() -> new IllegalStateException("No hay una caja abierta. Abre un turno antes de generar un QR CoDi."));
        staffValidator.findActiveStaff(staffId, clinicId)
                .orElseThrow(() -> new IllegalArgumentException("El empleado indicado no existe o no está activo en esta clínica."));
        bankAccountValidator.findActiveDebitAccount(bankAccountId, clinicId)
                .orElseThrow(() -> new IllegalArgumentException("La cuenta bancaria no existe, no está activa o no admite pagos de pacientes."));

        TicketEntity ticket = ticketRepository.findPendingByIdAndClinicIdForUpdate(ticketId, clinicId, TicketStatus.ACTIVE)
                .orElseThrow(() -> new IllegalArgumentException("El cargo pendiente no existe o ya fue cobrado."));
        if (ticket.getCashSessionId() != null || ticket.getPaymentLines() == null || !ticket.getPaymentLines().isEmpty()) {
            throw new IllegalArgumentException("El cargo ya no está pendiente de pago.");
        }

        LocalDateTime now = LocalDateTime.now();
        CodiQrIntentEntity intent = intentRepository.findByClinicIdAndTicketIdForUpdate(clinicId, ticketId).orElse(null);
        if (intent != null && PAID.equals(intent.getStatus())) {
            Ticket paidTicket = ticketsUseCase.getTicket(actingUserId, ticketId, clinicId);
            return toResponse(intent, paidTicket);
        }
        if (intent != null && REVIEW_REQUIRED.equals(intent.getStatus())) {
            return toResponse(intent, null);
        }
        if (intent != null && ISSUED.equals(intent.getStatus()) && intent.getExpiresAt().isAfter(now)) {
            return toResponse(intent, null);
        }

        BigDecimal amount = requestedAmount;
        if (amount == null || amount.signum() <= 0 || amount.stripTrailingZeros().scale() > 2
                || amount.compareTo(ticket.getTotalAmount()) > 0) {
            throw new IllegalArgumentException("El monto del QR debe ser mayor a cero y no exceder el saldo del cargo.");
        }
        String concept = safeConcept(ticket.getConcept(), ticket.getFolio());
        var createdQr = peyCodiQrPort.createFixedQr(clinicId, new PeyCodiQrPort.CreateQrCommand(
                amount,
                concept,
                QR_EXPIRATION_SECONDS,
                Map.of("clinicId", clinicId.toString(), "ticketId", ticketId.toString())
        ));
        LocalDateTime expiresAt = now.plusSeconds(QR_EXPIRATION_SECONDS);
        if (intent == null) {
            intent = CodiQrIntentEntity.builder()
                    .id(UUID.randomUUID())
                    .clinicId(clinicId)
                    .ticketId(ticketId)
                    .createdAt(now)
                    .build();
        }
        intent.setStaffId(staffId);
        intent.setBankAccountId(bankAccountId);
        intent.setAmount(amount);
        intent.setPeyQrId(createdQr.peyQrId());
        intent.setQrString(createdQr.qrString());
        intent.setQrImageBase64(createdQr.qrImageBase64());
        intent.setStatus(ISSUED);
        intent.setTransactionId(null);
        intent.setTransactionIds(null);
        intent.setReviewReason(null);
        intent.setPaidAt(null);
        intent.setExpiresAt(expiresAt);
        intent.setUpdatedAt(now);
        return toResponse(intentRepository.saveAndFlush(intent), null);
    }

    public CodiQrResponse getQrStatus(UUID actingUserId, UUID clinicId, UUID ticketId) {
        requirePermission(clinicId, actingUserId, StaffPermission.MANAGE_CODI_PAYMENTS,
                "Los pagos con CoDi están disponibles a partir del plan Pro.");
        requirePermission(clinicId, actingUserId, StaffPermission.VIEW_CASH,
                "No tienes permiso para consultar la caja de esta clínica.");
        requirePermission(clinicId, actingUserId, StaffPermission.CREATE_CHARGES,
                "No tienes permiso para confirmar cobros de esta clínica.");

        CodiQrIntentEntity intent = intentRepository.findByClinicIdAndTicketId(clinicId, ticketId)
                .orElseThrow(() -> new IllegalArgumentException("No existe un QR CoDi para este cargo en la clínica."));
        Ticket currentTicket = ticketsUseCase.getTicket(actingUserId, ticketId, clinicId);
        if (PAID.equals(intent.getStatus())) {
            return toResponse(intent, currentTicket);
        }
        if (REVIEW_REQUIRED.equals(intent.getStatus())) {
            return toResponse(intent, currentTicket.paymentStatus() == TicketPaymentStatus.PAID ? currentTicket : null);
        }
        if (EXPIRED.equals(intent.getStatus())) {
            return toResponse(intent, null);
        }

        List<PaidTransaction> paidTransactions = peyCodiQrPort.findPaidTransactions(clinicId, intent.getPeyQrId());
        if (paidTransactions.size() > 1) {
            List<String> transactionIds = paidTransactions.stream().map(PaidTransaction::peyTransactionId).toList();
            String reason = "Pey confirmó más de un pago para el mismo QR; requiere conciliación manual.";
            CodiQrIntentEntity reviewed = updateIntent(clinicId, ticketId, current -> {
                current.setStatus(REVIEW_REQUIRED);
                current.setTransactionId(null);
                current.setTransactionIds(writeStringList(transactionIds));
                current.setReviewReason(reason);
                current.setPaidAt(LocalDateTime.now());
            });
            return toResponse(reviewed, currentTicket.paymentStatus() == TicketPaymentStatus.PAID ? currentTicket : null);
        }

        if (paidTransactions.size() == 1) {
            PaidTransaction transaction = paidTransactions.get(0);
            String transactionId = transaction.peyTransactionId();
            if (transaction.amountMxn().compareTo(intent.getAmount()) != 0) {
                String reason = "El monto confirmado por Pey no coincide con el importe del cargo; requiere conciliación manual.";
                CodiQrIntentEntity reviewed = updateIntent(clinicId, ticketId, current -> {
                    current.setStatus(REVIEW_REQUIRED);
                    current.setTransactionId(transactionId);
                    current.setTransactionIds(writeStringList(List.of(transactionId)));
                    current.setReviewReason(reason);
                    current.setPaidAt(LocalDateTime.now());
                });
                return toResponse(reviewed, currentTicket.paymentStatus() == TicketPaymentStatus.PAID ? currentTicket : null);
            }

            if (currentTicket.paymentStatus() == TicketPaymentStatus.PAID) {
                boolean sameCodiPayment = currentTicket.getPaymentLines().stream().anyMatch(line ->
                        line.getMethod() == PaymentMethod.CODI && transactionId.equals(line.getReference()));
                if (sameCodiPayment) {
                    CodiQrIntentEntity paid = markPaid(clinicId, ticketId, transactionId);
                    return toResponse(paid, currentTicket);
                }
                String reason = "El cargo ya tiene otro pago registrado; el pago CoDi requiere conciliación manual.";
                CodiQrIntentEntity reviewed = updateIntent(clinicId, ticketId, current -> {
                    current.setStatus(REVIEW_REQUIRED);
                    current.setTransactionId(transactionId);
                    current.setTransactionIds(writeStringList(List.of(transactionId)));
                    current.setReviewReason(reason);
                    current.setPaidAt(LocalDateTime.now());
                });
                return toResponse(reviewed, currentTicket);
            }

            try {
                Ticket paidTicket = ticketsUseCase.collectPendingTicket(actingUserId, ticketId, clinicId,
                        new CollectPendingTicketCommand(intent.getStaffId(), List.of(new PaymentLineCommand(
                                PaymentMethod.CODI, transaction.amountMxn(), transactionId, intent.getBankAccountId()))));
                CodiQrIntentEntity paid = markPaid(clinicId, ticketId, transactionId);
                return toResponse(paid, paidTicket);
            } catch (RuntimeException ignored) {
                // The provider already confirmed the transfer. Keep it visible for manual reconciliation
                // if the ticket could not be collected (for example, because there is no open cash session).
                Ticket refreshedTicket = ticketsUseCase.getTicket(actingUserId, ticketId, clinicId);
                boolean sameCodiPayment = refreshedTicket.getPaymentLines() != null && refreshedTicket.getPaymentLines().stream().anyMatch(line ->
                        line.getMethod() == PaymentMethod.CODI && transactionId.equals(line.getReference()));
                if (sameCodiPayment) {
                    CodiQrIntentEntity paid = markPaid(clinicId, ticketId, transactionId);
                    return toResponse(paid, refreshedTicket);
                }
                String reason = "Pey confirmó el pago, pero Caja no pudo registrarlo automáticamente. Requiere conciliación manual.";
                CodiQrIntentEntity reviewed = updateIntent(clinicId, ticketId, current -> {
                    current.setStatus(REVIEW_REQUIRED);
                    current.setTransactionId(transactionId);
                    current.setTransactionIds(writeStringList(List.of(transactionId)));
                    current.setReviewReason(reason);
                    current.setPaidAt(LocalDateTime.now());
                });
                return toResponse(reviewed, null);
            }
        }

        if (!intent.getExpiresAt().isAfter(LocalDateTime.now())) {
            CodiQrIntentEntity expired = updateIntent(clinicId, ticketId, current -> {
                if (ISSUED.equals(current.getStatus())) current.setStatus(EXPIRED);
            });
            return toResponse(expired, null);
        }
        return toResponse(intent, null);
    }

    @Transactional(readOnly = true)
    public List<CodiQrAttemptResponse> listAttempts(UUID actingUserId, UUID clinicId) {
        requirePermission(clinicId, actingUserId, StaffPermission.MANAGE_CODI_PAYMENTS,
                "Los pagos con CoDi están disponibles a partir del plan Pro.");
        requirePermission(clinicId, actingUserId, StaffPermission.VIEW_CASH,
                "No tienes permiso para consultar la caja de esta clínica.");
        return intentRepository.findByClinicIdOrderByCreatedAtDesc(clinicId).stream()
                .map(intent -> {
                    TicketEntity ticket = ticketRepository.findByIdAndClinicId(intent.getTicketId(), clinicId).orElse(null);
                    if (ticket == null) return null;
                    return new CodiQrAttemptResponse(
                            intent.getTicketId(), ticket.getPatientId(), intent.getAmount(), intent.getStatus(),
                            intent.getCreatedAt(), intent.getExpiresAt(),
                            intent.getTransactionId(), intent.getPaidAt(), readStringList(intent.getTransactionIds()), intent.getReviewReason());
                })
                .filter(java.util.Objects::nonNull)
                .toList();
    }

    private CodiQrIntentEntity markPaid(UUID clinicId, UUID ticketId, String transactionId) {
        return updateIntent(clinicId, ticketId, current -> {
            current.setStatus(PAID);
            current.setTransactionId(transactionId);
            current.setTransactionIds(writeStringList(List.of(transactionId)));
            current.setReviewReason(null);
            current.setPaidAt(current.getPaidAt() == null ? LocalDateTime.now() : current.getPaidAt());
        });
    }

    private CodiQrIntentEntity updateIntent(UUID clinicId, UUID ticketId, java.util.function.Consumer<CodiQrIntentEntity> change) {
        return transactionTemplate.execute(status -> {
            CodiQrIntentEntity current = intentRepository.findByClinicIdAndTicketIdForUpdate(clinicId, ticketId)
                    .orElseThrow(() -> new IllegalArgumentException("El intento CoDi ya no existe en esta clínica."));
            change.accept(current);
            current.setUpdatedAt(LocalDateTime.now());
            return intentRepository.saveAndFlush(current);
        });
    }

    private CodiQrResponse toResponse(CodiQrIntentEntity intent, Ticket ticket) {
        return new CodiQrResponse(intent.getStatus(), intent.getQrImageBase64(), intent.getQrString(), intent.getExpiresAt(),
                intent.getAmount(),
                ticket == null ? null : CodiTicketResponseMapper.toResponse(ticket),
                readStringList(intent.getTransactionIds()), intent.getReviewReason());
    }

    private void requirePermission(UUID clinicId, UUID actingUserId, StaffPermission permission, String message) {
        if (actingUserId == null || !permissionChecker.hasPermission(clinicId, actingUserId, permission)) {
            throw new com.jclinical.core.security.ClinicAccessDeniedException(message);
        }
    }

    private String safeConcept(String concept, Integer folio) {
        String value = concept == null || concept.isBlank() ? "Pago ticket " + folio : concept.trim();
        return value.length() <= 40 ? value : value.substring(0, 40);
    }

    private String writeStringList(List<String> values) {
        try {
            return objectMapper.writeValueAsString(values);
        } catch (Exception exception) {
            throw new IllegalStateException("No se pudo guardar la lista de transacciones CoDi.", exception);
        }
    }

    private List<String> readStringList(String value) {
        if (value == null || value.isBlank()) return List.of();
        try {
            return objectMapper.readValue(value, STRING_LIST);
        } catch (Exception ignored) {
            return List.of(value);
        }
    }
}
