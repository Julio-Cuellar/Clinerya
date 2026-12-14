package com.jclinical.automation.infra.config;

import com.jclinical.automation.domain.ports.in.HandlePaymentEventsUseCase;
import com.jclinical.automation.domain.ports.in.HandleStaffPaymentActionsUseCase;
import com.jclinical.automation.domain.ports.in.RetryPaymentUseCase;
import com.jclinical.automation.domain.service.PaymentEventService;
import com.jclinical.automation.domain.service.StaffPaymentActionService;
import com.jclinical.core.events.PaymentQrResendRequestedEvent;
import com.jclinical.core.events.PaymentCodiConfirmedEvent;
import com.jclinical.core.events.PaymentCodiFailedEvent;
import com.jclinical.core.events.PaymentCodiIssuedEvent;
import com.jclinical.core.events.PaymentCodiQueuedEvent;
import com.jclinical.core.events.PaymentCodiSuspendedEvent;
import com.jclinical.core.events.PaymentRetryRejectedEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * Envoltorio transaccional de los consumidores de pago y del reintento: inbox, solicitud, agenda, outbox y cola al
 * paciente comparten el mismo DataSource y transaction manager, de modo que un fallo antes del commit revierte todo
 * (incluido el inbox) y el redelivery lo reaplica; el ACK ocurre despues del commit (N-10).
 */
@Service
@Primary
@RequiredArgsConstructor
public class TransactionalPaymentEvents implements HandlePaymentEventsUseCase, RetryPaymentUseCase, HandleStaffPaymentActionsUseCase {

    private final PaymentEventService payments;
    private final StaffPaymentActionService staffActions;

    @Override
    @Transactional
    public void handle(PaymentQrResendRequestedEvent event) {
        staffActions.handle(event);
    }

    @Override
    @Transactional
    public void onQueued(PaymentCodiQueuedEvent event) {
        payments.onQueued(event);
    }

    @Override
    @Transactional
    public void onIssued(PaymentCodiIssuedEvent event) {
        payments.onIssued(event);
    }

    @Override
    @Transactional
    public void onSuspended(PaymentCodiSuspendedEvent event) {
        payments.onSuspended(event);
    }

    @Override
    @Transactional
    public void onFailed(PaymentCodiFailedEvent event) {
        payments.onFailed(event);
    }

    @Override
    @Transactional
    public void onRetryRejected(PaymentRetryRejectedEvent event) {
        payments.onRetryRejected(event);
    }

    @Override
    @Transactional
    public void onConfirmed(PaymentCodiConfirmedEvent event) {
        payments.onConfirmed(event);
    }

    @Override
    @Transactional
    public RetryResult retry(UUID clinicId, UUID requestId) {
        return payments.retry(clinicId, requestId);
    }
}
