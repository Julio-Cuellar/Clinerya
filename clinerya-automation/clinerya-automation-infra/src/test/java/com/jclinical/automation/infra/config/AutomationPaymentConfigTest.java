package com.jclinical.automation.infra.config;

import com.jclinical.automation.domain.service.PaymentWindowPolicy;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * M_barrido y la ventana de pago son propiedades de configuracion; una combinacion invalida debe impedir el
 * arranque (O-I). El cableado del anticipo vive en {@link AutomationDepositConfigTest}.
 */
class AutomationPaymentConfigTest {

    private final AutomationConfig config = new AutomationConfig();

    @Test
    void theDefaultPolicyIsAThirtyMinuteWindowWithAThreeMinuteSweepMargin() {
        PaymentWindowPolicy policy = config.automationPaymentWindowPolicy("PT30M", "PT3M", "PT1M");

        assertEquals(Duration.ofMinutes(30), policy.paymentWindow());
        assertEquals(Duration.ofMinutes(3), policy.sweepMargin());
        assertEquals(Duration.ofMinutes(1), policy.issueBudget());
    }

    @Test
    void aWindowThatDoesNotExceedTheSweepMarginPlusTheBudgetStopsTheStartup() {
        assertThrows(IllegalArgumentException.class, () -> config.automationPaymentWindowPolicy("PT4M", "PT3M", "PT1M"));
    }

    @Test
    void anUnparseableDurationStopsTheStartup() {
        assertThrows(RuntimeException.class, () -> config.automationPaymentWindowPolicy("treinta minutos", "PT3M", "PT1M"));
    }

    @Test
    void theSweepRunsEachRequestInItsOwnTransaction() {
        AtomicInteger begun = new AtomicInteger();
        PlatformTransactionManager manager = new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                begun.incrementAndGet();
                return new SimpleTransactionStatus();
            }

            @Override
            public void commit(TransactionStatus status) {
            }

            @Override
            public void rollback(TransactionStatus status) {
            }
        };

        var boundary = config.automationRequestTransactions(manager);
        assertEquals("a", boundary.execute(() -> "a"));
        assertEquals("b", boundary.execute(() -> "b"));

        assertEquals(2, begun.get());
        assertTrue(boundary != null);
    }

    @Test
    void thePaymentEventServiceIsWiredWithTheCoreQrPortAndTheAlerts() {
        var service = config.automationPaymentEventService(
                org.mockito.Mockito.mock(com.jclinical.automation.domain.ports.out.AppointmentRequestRepositoryPort.class),
                org.mockito.Mockito.mock(com.jclinical.automation.domain.ports.out.ConsumedEventsPort.class),
                org.mockito.Mockito.mock(com.jclinical.automation.domain.ports.out.SlotBookingPort.class),
                org.mockito.Mockito.mock(com.jclinical.core.events.DomainEventPublisherPort.class),
                org.mockito.Mockito.mock(com.jclinical.automation.domain.ports.out.OutboundMessageQueuePort.class),
                config.automationPaymentEventAlerts(),
                org.mockito.Mockito.mock(com.jclinical.core.payments.PaymentQrPort.class),
                config.automationPaymentWindowPolicy("PT30M", "PT3M", "PT1M"));

        assertTrue(service != null);
    }

    @Test
    void theStaffPaymentActionServiceUsesTheRequestInboxQueueQrAndIssuedPhasePorts() {
        var service = config.automationStaffPaymentActionService(
                org.mockito.Mockito.mock(com.jclinical.automation.domain.ports.out.AppointmentRequestRepositoryPort.class),
                org.mockito.Mockito.mock(com.jclinical.automation.domain.ports.out.ConsumedEventsPort.class),
                org.mockito.Mockito.mock(com.jclinical.automation.domain.ports.out.SlotBookingPort.class),
                org.mockito.Mockito.mock(com.jclinical.core.events.DomainEventPublisherPort.class),
                org.mockito.Mockito.mock(com.jclinical.automation.domain.ports.out.OutboundMessageQueuePort.class),
                org.mockito.Mockito.mock(com.jclinical.core.payments.PaymentQrPort.class),
                org.mockito.Mockito.mock(com.jclinical.automation.domain.ports.out.PaymentProgressPort.class));

        assertTrue(service != null);
    }
}
