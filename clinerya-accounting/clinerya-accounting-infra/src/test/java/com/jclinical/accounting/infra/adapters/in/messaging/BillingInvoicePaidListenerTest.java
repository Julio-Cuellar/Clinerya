package com.jclinical.accounting.infra.adapters.in.messaging;

import com.jclinical.accounting.domain.model.JournalEntry;
import com.jclinical.accounting.domain.model.JournalLine;
import com.jclinical.accounting.domain.ports.in.RecordSubscriptionRevenueUseCase;
import com.jclinical.core.events.BillingInvoicePaidEvent;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BillingInvoicePaidListenerTest {

    private static final UUID CLINIC = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final Instant PAID_AT = Instant.parse("2026-12-07T18:30:00Z");

    private final RecordSubscriptionRevenueUseCase useCase = mock(RecordSubscriptionRevenueUseCase.class);
    private final BillingInvoicePaidListener listener = new BillingInvoicePaidListener(useCase);

    @Test
    void handsTheEventToThePlatformLedger() {
        BillingInvoicePaidEvent event = event();
        JournalEntry entry = JournalEntry.builder().id(UUID.randomUUID()).lines(List.of(
                JournalLine.builder().debit(new BigDecimal("346.84")).credit(BigDecimal.ZERO).build())).build();
        when(useCase.recordInvoicePaid(event)).thenReturn(Optional.of(entry));

        listener.onBillingInvoicePaid(event);

        verify(useCase).recordInvoicePaid(event);
    }

    @Test
    void aResentOrZeroInvoiceIsNotAnError() {
        BillingInvoicePaidEvent event = event();
        when(useCase.recordInvoicePaid(event)).thenReturn(Optional.empty());

        listener.onBillingInvoicePaid(event);

        verify(useCase).recordInvoicePaid(event);
    }

    @Test
    void aRejectedEventPropagatesSoTheContainerSendsItToTheErrorQueue() {
        BillingInvoicePaidEvent event = event();
        when(useCase.recordInvoicePaid(event)).thenThrow(new IllegalArgumentException("incompleto"));

        assertThrows(IllegalArgumentException.class, () -> listener.onBillingInvoicePaid(event));
    }

    @Test
    void aNullPayloadIsRejectedByTheUseCaseAndNotSwallowed() {
        when(useCase.recordInvoicePaid(null)).thenThrow(new IllegalArgumentException("obligatorio"));

        assertThrows(IllegalArgumentException.class, () -> listener.onBillingInvoicePaid(null));
    }

    /** El despachador de Billing publica el JSON de la bandeja de salida como mapa; el listener lo recibe tipado. */
    @Test
    void theOutboxJsonWithAnIsoDateConvertsIntoTheEvent() {
        String json = "{\"sourceEventId\":\"stripe-invoice:in_1\",\"clinicId\":\"" + CLINIC + "\","
                + "\"subscriptionId\":\"sub_1\",\"invoiceId\":\"in_1\",\"planCode\":\"PLUS\","
                + "\"amountPaidCents\":34684,\"currency\":\"mxn\",\"paidAt\":\"2026-12-07T18:30:00Z\"}";

        assertEquals(event(), convert(json));
    }

    @Test
    void theOutboxJsonWithANumericDateConvertsIntoTheEvent() {
        String json = "{\"sourceEventId\":\"stripe-invoice:in_1\",\"clinicId\":\"" + CLINIC + "\","
                + "\"subscriptionId\":\"sub_1\",\"invoiceId\":\"in_1\",\"planCode\":\"PLUS\","
                + "\"amountPaidCents\":34684,\"currency\":\"mxn\",\"paidAt\":" + PAID_AT.getEpochSecond() + ".000000000}";

        assertEquals(event(), convert(json));
    }

    private static BillingInvoicePaidEvent event() {
        return new BillingInvoicePaidEvent("stripe-invoice:in_1", CLINIC, "sub_1", "in_1", "PLUS",
                34684L, "mxn", PAID_AT);
    }

    private static BillingInvoicePaidEvent convert(String json) {
        MessageProperties properties = new MessageProperties();
        properties.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        properties.setHeader("__TypeId__", "java.util.LinkedHashMap");
        properties.setInferredArgumentType(BillingInvoicePaidEvent.class);
        Message message = new Message(json.getBytes(StandardCharsets.UTF_8), properties);
        return (BillingInvoicePaidEvent) new Jackson2JsonMessageConverter().fromMessage(message);
    }
}
