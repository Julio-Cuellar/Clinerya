package com.jclinical.payments.infra.adapters.in.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.payments.domain.webhook.PeyWebhookFields;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Formato documentado por Pey (docs.pey.mx/docs/webhooks/codi): cuerpo plano, monto en pesos MXN. */
class JacksonPeyWebhookPayloadReaderTest {

    private final JacksonPeyWebhookPayloadReader reader = new JacksonPeyWebhookPayloadReader(new ObjectMapper());

    @Test
    void readsARealQrPaymentReceivedBody() {
        PeyWebhookFields fields = reader.read("""
                {"amount":150,"apiKeyId":"01M3QMMR6X9CBVDY1SF3G8QWNW","bankAccountId":"01JBAVWE4NS5TGXHWGMX3KH23Q",
                 "codiQrId":"35a13c183a","concept":"(dev) Order 345","datePaid":1790724818,
                 "metadata":{"clabe":"000000000000000000","trackingKey":"0192191042"},
                 "numRef":"34567","transactionId":"01M3QR8H0RH0XBCKYYD242YXNV","type":"codi.qr.payment_received"}
                """).orElseThrow();

        assertEquals(new PeyWebhookFields("codi.qr.payment_received", "01M3QR8H0RH0XBCKYYD242YXNV",
                "35a13c183a", 15000L), fields);
        assertTrue(fields.complete());
    }

    @Test
    void aPushPaymentUsesItsTransactionIdAsTheChargeHandle() {
        PeyWebhookFields fields = reader.read("""
                {"amount":100.5,"apiKeyId":"k","concept":"c","datePaid":1790724758,"metadata":{},
                 "numRef":"4567","transactionId":"01M3QR5E7XHXMNZDEPFH3JAWS0","type":"codi.pn.payment_received"}
                """).orElseThrow();

        assertEquals(new PeyWebhookFields("codi.pn.payment_received", "01M3QR5E7XHXMNZDEPFH3JAWS0", "01M3QR5E7XHXMNZDEPFH3JAWS0", 10050L), fields);
        assertTrue(fields.complete());
    }

    @Test
    void amountsInPesosBecomeExactCentsAndAnythingAmbiguousIsUnknown() {
        assertEquals(1L, cents("0.01"));
        assertEquals(15000L, cents("150"));
        assertEquals(15000L, cents("150.00"));
        assertEquals(10050L, cents("100.5"));
        assertNull(cents("100.505"));          // fracción de centavo: no se adivina
        assertNull(cents("\"150\""));          // texto
        assertNull(cents("-1"));
        assertNull(cents("0"));
        assertNull(cents("1e400"));
    }

    @Test
    void missingFieldsMakeItIncompleteAndNonJsonIsEmpty() {
        assertFalse(reader.read("{\"type\":\"codi.qr.payment_received\"}").orElseThrow().complete());
        assertFalse(reader.read("{\"type\":\"  \",\"transactionId\":\"x\"}").orElseThrow().complete());
        assertTrue(reader.read("no es json").isEmpty());
        assertTrue(reader.read("[1,2]").isEmpty());
        assertTrue(reader.read("").isEmpty());
    }

    private Long cents(String amountJson) {
        return reader.read("{\"type\":\"codi.qr.payment_received\",\"transactionId\":\"x\",\"amount\":" + amountJson + "}")
                .orElseThrow().paidAmountCents();
    }
}
