package com.jclinical.payments.infra.pey;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PeyErrorRedactorTest {
    @Test void masksStructuredSecretsPersonalDataAndLongNumbersInOneBoundedLine() {
        String input = "{\"message\":\"falló\",\"qrString\":\"qr-vivo\",\"phoneNumber\":\"5512345678\", " +
                "\"apiKey\":\"gemini_test_abc\",\"clabe\":\"123456789012345678\"} correo test@example.com\ntexto";
        String redacted = PeyErrorRedactor.redact(input, "gemini_test_abc");
        assertFalse(redacted.contains("qr-vivo"));
        assertFalse(redacted.contains("5512345678"));
        assertFalse(redacted.contains("gemini_test_abc"));
        assertFalse(redacted.contains("123456789012345678"));
        assertFalse(redacted.contains("test@example.com"));
        assertFalse(redacted.contains("\n"));
        assertTrue(redacted.length() <= 300);
    }

    @Test void truncatesLongInput() {
        assertEquals(300, PeyErrorRedactor.redact("x".repeat(400)).length());
    }
}
