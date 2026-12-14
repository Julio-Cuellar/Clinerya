package com.jclinical.payments.infra.adapters.in.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.payments.domain.webhook.PeyWebhookFields;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JacksonPeyWebhookPayloadReaderTest {

    private final JacksonPeyWebhookPayloadReader reader = new JacksonPeyWebhookPayloadReader(new ObjectMapper());

    @Test
    void readsOnlyTheMinimalFields() {
        PeyWebhookFields fields = reader.read("""
                {"type":"payment.completed","data":{"transactionId":"01JEXYZ","chargeId":"chg_1",
                 "amountCents":15000,"payer":{"name":"no se lee","clabe":"no se lee"}}}
                """).orElseThrow();

        assertEquals(new PeyWebhookFields("payment.completed", "01JEXYZ", "chg_1", 15000L), fields);
        assertTrue(fields.complete());
    }

    @Test
    void aDecimalOrTextAmountIsUnknownNotGuessed() {
        assertNull(reader.read("{\"type\":\"t\",\"data\":{\"transactionId\":\"x\",\"amountCents\":150.5}}")
                .orElseThrow().paidAmountCents());
        assertNull(reader.read("{\"type\":\"t\",\"data\":{\"transactionId\":\"x\",\"amountCents\":\"150\"}}")
                .orElseThrow().paidAmountCents());
        assertNull(reader.read("{\"type\":\"t\",\"data\":{\"transactionId\":\"x\",\"amountCents\":-1}}")
                .orElseThrow().paidAmountCents());
    }

    @Test
    void missingFieldsMakeItIncompleteAndNonJsonIsEmpty() {
        assertFalse(reader.read("{\"type\":\"payment.completed\"}").orElseThrow().complete());
        assertFalse(reader.read("{\"type\":\"  \",\"data\":{\"transactionId\":\"x\"}}").orElseThrow().complete());
        assertTrue(reader.read("no es json").isEmpty());
        assertTrue(reader.read("[1,2]").isEmpty());
        assertTrue(reader.read("").isEmpty());
    }
}
