package com.jclinical.billing.infra.adapters.in.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.jclinical.billing.infra.adapters.out.stripe.StripeSignatureVerifier;
import com.jclinical.billing.infra.config.StripeWebhookProcessor;
import com.jclinical.billing.infra.config.WebhookResult;
import org.junit.jupiter.api.Test;

class StripeWebhookControllerTest {

    private final StripeSignatureVerifier verifier = mock(StripeSignatureVerifier.class);
    private final StripeWebhookProcessor processor = mock(StripeWebhookProcessor.class);
    private final StripeWebhookController controller = new StripeWebhookController(verifier, processor);

    @Test
    void rejectsEventsWithAnInvalidSignatureWithoutProcessingThem() {
        when(verifier.verify("{}", "bad")).thenReturn(false);

        var response = controller.receive("{}", "bad");

        assertEquals(400, response.getStatusCode().value());
        verify(processor, never()).process(any());
    }

    @Test
    void processesEventsWithAValidSignatureOverTheRawBody() {
        when(verifier.verify("{\"id\":\"evt_1\"}", "ok")).thenReturn(true);
        when(processor.process("{\"id\":\"evt_1\"}")).thenReturn(WebhookResult.PROCESSED);

        var response = controller.receive("{\"id\":\"evt_1\"}", "ok");

        assertEquals(200, response.getStatusCode().value());
        assertEquals("PROCESSED", response.getBody().get("status"));
    }

    @Test
    void acknowledgesDuplicatesWith200SoStripeStopsRetrying() {
        when(verifier.verify(any(), any())).thenReturn(true);
        when(processor.process(any())).thenReturn(WebhookResult.DUPLICATE_EVENT);

        assertEquals(200, controller.receive("{}", "ok").getStatusCode().value());
    }

    @Test
    void malformedPayloadsAnswer400() {
        when(verifier.verify(any(), any())).thenReturn(true);
        when(processor.process(any())).thenThrow(new IllegalArgumentException("sin id"));

        assertEquals(400, controller.receive("{}", "ok").getStatusCode().value());
    }

    @Test
    void processingFailuresPropagateSoStripeRetries() {
        when(verifier.verify(any(), any())).thenReturn(true);
        when(processor.process(any())).thenThrow(new IllegalStateException("db caida"));

        assertThrows(IllegalStateException.class, () -> controller.receive("{}", "ok"));
    }
}
