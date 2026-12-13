package com.jclinical.payments.infra.config;

import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.payments.domain.fraud.FraudReviewPort;
import com.jclinical.payments.domain.intent.IntentSettlementPort;
import com.jclinical.payments.domain.intent.PaymentIntentPort;
import com.jclinical.payments.domain.ledger.PaymentLedgerPort;
import com.jclinical.payments.domain.tx.Atomic;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.mock;

class PaymentFraudCompletedConfigTest {

    @Test
    void theServiceIsAssembledFromThePortsAndTheSharedOutbox() {
        var config = new PaymentFraudCompletedConfig();
        var events = new PaymentWebhookDispatchConfig().outboxPaymentEvents(mock(DomainEventPublisherPort.class));

        assertNotNull(config.fraudReviewPort(mock(JdbcTemplate.class)));
        assertNotNull(config.fraudCompletedService(mock(FraudReviewPort.class), mock(PaymentIntentPort.class),
                mock(PaymentLedgerPort.class), mock(IntentSettlementPort.class), events, events, Atomic.NONE));
    }
}
