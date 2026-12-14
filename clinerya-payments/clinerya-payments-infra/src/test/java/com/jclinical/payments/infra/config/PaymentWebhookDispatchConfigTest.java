package com.jclinical.payments.infra.config;

import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.payments.domain.agenda.HoldReadPort;
import com.jclinical.payments.domain.conflict.HardConflictService;
import com.jclinical.payments.domain.fraud.PostWebhookContextPort;
import com.jclinical.payments.domain.intent.IntentSettlementPort;
import com.jclinical.payments.domain.intent.PaymentIntentPort;
import com.jclinical.payments.domain.tx.Atomic;
import com.jclinical.payments.domain.webhook.IntentLinkPort;
import com.jclinical.payments.domain.webhook.WebhookDispatchPort;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;

class PaymentWebhookDispatchConfigTest {

    private final PaymentWebhookDispatchConfig config = new PaymentWebhookDispatchConfig();
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);

    @Test
    void theServicesAreAssembledFromThePorts() {
        var events = config.outboxPaymentEvents(mock(DomainEventPublisherPort.class));
        WebhookDispatchPort inbox = config.webhookDispatchPort(jdbc, "codi.qr.payment_received");

        assertNotNull(config.webhookProcessingService(inbox, mock(IntentLinkPort.class), mock(PaymentIntentPort.class),
                mock(HardConflictService.class), mock(IntentSettlementPort.class), mock(PostWebhookContextPort.class),
                mock(HoldReadPort.class), events, Atomic.NONE, 3));
        assertNotNull(config.peyWebhookDispatchScheduler(
                config.webhookProcessingService(inbox, mock(IntentLinkPort.class), mock(PaymentIntentPort.class),
                        mock(HardConflictService.class), mock(IntentSettlementPort.class),
                        mock(PostWebhookContextPort.class), mock(HoldReadPort.class), events, Atomic.NONE, 3), 50));
    }

    @Test
    void anEmptySettledEventTypeListIsAConfigurationError() {
        assertThrows(IllegalArgumentException.class, () -> config.webhookDispatchPort(jdbc, " , "));
    }
}
