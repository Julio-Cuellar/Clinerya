package com.jclinical.notifications.infra.adapters.in.messaging;

import com.jclinical.core.events.BillingEntitlementChangedEvent;
import com.jclinical.core.events.BillingPaymentFailedEvent;
import com.jclinical.notifications.domain.ports.in.NotifyBillingEventsUseCase;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class BillingNotificationListenersTest {

    private static final UUID CLINIC = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final Instant NOW = Instant.parse("2026-12-07T18:30:00Z");
    private static final Instant GRACE_UNTIL = Instant.parse("2026-12-14T18:30:00Z");

    private final NotifyBillingEventsUseCase useCase = mock(NotifyBillingEventsUseCase.class);
    private final BillingPaymentFailedListener failedListener = new BillingPaymentFailedListener(useCase);
    private final BillingEntitlementChangedListener changedListener = new BillingEntitlementChangedListener(useCase);

    @Test
    void paymentFailedListenerDelegatesTheEvent() {
        BillingPaymentFailedEvent event = failed();

        failedListener.onBillingPaymentFailed(event);

        verify(useCase).onPaymentFailed(event);
    }

    @Test
    void entitlementChangedListenerDelegatesTheEvent() {
        BillingEntitlementChangedEvent event = changed();

        changedListener.onBillingEntitlementChanged(event);

        verify(useCase).onEntitlementChanged(event);
    }

    @Test
    void aRejectedEventPropagatesSoTheContainerSendsItToTheErrorQueue() {
        BillingPaymentFailedEvent bad = failed();
        BillingEntitlementChangedEvent worse = changed();
        doThrow(new IllegalArgumentException("incompleto")).when(useCase).onPaymentFailed(bad);
        doThrow(new IllegalArgumentException("incompleto")).when(useCase).onEntitlementChanged(worse);

        assertThrows(IllegalArgumentException.class, () -> failedListener.onBillingPaymentFailed(bad));
        assertThrows(IllegalArgumentException.class, () -> changedListener.onBillingEntitlementChanged(worse));
    }

    @Test
    void theOutboxJsonOfPaymentFailedConvertsIntoTheEvent() {
        String json = "{\"sourceEventId\":\"stripe-event:evt_1\",\"clinicId\":\"" + CLINIC + "\","
                + "\"subscriptionId\":\"sub_1\",\"invoiceId\":\"in_1\",\"planCode\":\"PLUS\","
                + "\"graceUntil\":\"2026-12-14T18:30:00Z\",\"occurredAt\":\"2026-12-07T18:30:00Z\"}";

        assertEquals(failed(), convert(json, BillingPaymentFailedEvent.class));
    }

    @Test
    void theOutboxJsonOfEntitlementChangedConvertsIntoTheEventWithNumericDates() {
        String json = "{\"sourceEventId\":\"ev-1\",\"clinicId\":\"" + CLINIC + "\",\"planCode\":\"PRO\","
                + "\"status\":\"ACTIVE\",\"previousPlanCode\":\"PLUS\",\"previousStatus\":\"ACTIVE\","
                + "\"extraUsers\":2,\"extraStorageBytes\":0,\"occurredAt\":" + NOW.getEpochSecond() + ".000000000}";

        assertEquals(changed(), convert(json, BillingEntitlementChangedEvent.class));
    }

    private static BillingPaymentFailedEvent failed() {
        return new BillingPaymentFailedEvent("stripe-event:evt_1", CLINIC, "sub_1", "in_1", "PLUS", GRACE_UNTIL, NOW);
    }

    private static BillingEntitlementChangedEvent changed() {
        return new BillingEntitlementChangedEvent("ev-1", CLINIC, "PRO", "ACTIVE", "PLUS", "ACTIVE", 2, 0L, NOW);
    }

    private static Object convert(String json, Class<?> type) {
        MessageProperties properties = new MessageProperties();
        properties.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        properties.setHeader("__TypeId__", "java.util.LinkedHashMap");
        properties.setInferredArgumentType(type);
        return new Jackson2JsonMessageConverter()
                .fromMessage(new Message(json.getBytes(StandardCharsets.UTF_8), properties));
    }
}
