package com.jclinical.billing.infra.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.jclinical.billing.domain.stripe.BillingEvent;
import com.jclinical.billing.domain.stripe.BillingEventType;
import com.jclinical.billing.domain.stripe.HandleOutcome;
import com.jclinical.billing.domain.stripe.StripeBillingService;
import com.jclinical.billing.domain.stripe.StripeEventInboxPort;
import com.jclinical.billing.infra.adapters.out.stripe.StripeEventMapper;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class StripeWebhookProcessorTest {

    private static final String PAYLOAD = "{\"id\":\"evt_1\",\"type\":\"invoice.paid\",\"created\":1796644800,"
            + "\"data\":{\"object\":{\"id\":\"in_1\",\"subscription\":\"sub_1\"}}}";

    private final StripeEventInboxPort inbox = mock(StripeEventInboxPort.class);
    private final StripeBillingService service = mock(StripeBillingService.class);
    private final StripeWebhookProcessor processor =
            new StripeWebhookProcessor(inbox, new StripeEventMapper(), service);

    @Test
    void newEventsAreStoredAndHandledByTheDomain() {
        when(inbox.registerIfNew("evt_1", "invoice.paid", Instant.ofEpochSecond(1796644800L), PAYLOAD)).thenReturn(true);
        when(service.handle(any())).thenReturn(HandleOutcome.APPLIED);

        assertEquals(WebhookResult.PROCESSED, processor.process(PAYLOAD));

        verify(service).handle(any(BillingEvent.class));
    }

    @Test
    void repeatedEventsAreAcknowledgedWithoutTouchingThePlan() {
        when(inbox.registerIfNew(any(), any(), any(), any())).thenReturn(false);

        assertEquals(WebhookResult.DUPLICATE_EVENT, processor.process(PAYLOAD));

        verify(service, never()).handle(any());
    }

    @Test
    void unsupportedEventTypesAreRecordedButNotHandled() {
        String other = "{\"id\":\"evt_2\",\"type\":\"customer.created\",\"created\":1796644800,\"data\":{\"object\":{}}}";
        when(inbox.registerIfNew(any(), any(), any(), any())).thenReturn(true);

        assertEquals(WebhookResult.UNSUPPORTED_EVENT, processor.process(other));

        verify(service, never()).handle(any());
    }

    @Test
    void domainFailuresPropagateSoStripeRetriesAndTheInboxRollsBack() {
        when(inbox.registerIfNew(any(), any(), any(), any())).thenReturn(true);
        when(service.handle(any())).thenThrow(new IllegalStateException("boom"));

        assertThrows(IllegalStateException.class, () -> processor.process(PAYLOAD));
    }

    @Test
    void eventsWithoutIdAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> processor.process("{\"type\":\"invoice.paid\"}"));
        verify(inbox, never()).registerIfNew(any(), any(), any(), any());
        assertEquals(BillingEventType.INVOICE_PAID, BillingEventType.valueOf("INVOICE_PAID"));
    }
}
