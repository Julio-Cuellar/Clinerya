package com.jclinical.core.payments;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** A4b: el QR de cobro viaja entre modulos, pero su texto nunca debe llegar a un log por {@code toString()}. */
class PaymentQrTest {

    private static final String SECRET_QR = "00020101021226codi-secreto-del-qr";

    private static PaymentQr qr(String payload, long cents, int attempt) {
        return new PaymentQr(UUID.randomUUID(), attempt, payload, Instant.parse("2026-12-14T16:00:00Z"), cents);
    }

    @Test
    void toStringIsRedactedSoTheQrTextCannotLeakIntoLogs() {
        String text = qr(SECRET_QR, 50_000L, 1).toString();

        assertEquals("PaymentQr[redacted]", text);
        assertFalse(text.contains(SECRET_QR));
    }

    @Test
    void keepsTheValuesItWasBuiltWith() {
        UUID intent = UUID.randomUUID();
        Instant expires = Instant.parse("2026-12-14T16:00:00Z");

        PaymentQr qr = new PaymentQr(intent, 2, SECRET_QR, expires, 50_000L);

        assertEquals(intent, qr.intentId());
        assertEquals(2, qr.attemptNumber());
        assertEquals(SECRET_QR, qr.qrPayload());
        assertEquals(expires, qr.expiresAt());
        assertEquals(50_000L, qr.amountCents());
    }

    @Test
    void expiresAtIsOptionalButTheRestIsRequired() {
        new PaymentQr(UUID.randomUUID(), 1, SECRET_QR, null, 100L);

        assertThrows(NullPointerException.class, () -> new PaymentQr(null, 1, SECRET_QR, null, 100L));
        assertThrows(NullPointerException.class, () -> new PaymentQr(UUID.randomUUID(), 1, null, null, 100L));
    }

    @Test
    void rejectsBlankPayloadNonPositiveAmountAndAttemptBelowOne() {
        assertThrows(IllegalArgumentException.class, () -> qr("  ", 100L, 1));
        assertThrows(IllegalArgumentException.class, () -> qr(SECRET_QR, 0L, 1));
        assertThrows(IllegalArgumentException.class, () -> qr(SECRET_QR, -5L, 1));
        assertThrows(IllegalArgumentException.class, () -> qr(SECRET_QR, 100L, 0));
    }

    @Test
    void theImageIsOptionalAndNeverAppearsInToString() {
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', 1, 2, 3};
        PaymentQr withImage = new PaymentQr(java.util.UUID.randomUUID(), 1, "00020101", null, 1500L, png);
        PaymentQr withoutImage = new PaymentQr(java.util.UUID.randomUUID(), 1, "00020101", null, 1500L);

        org.junit.jupiter.api.Assertions.assertArrayEquals(png, withImage.qrImagePng());
        org.junit.jupiter.api.Assertions.assertNull(withoutImage.qrImagePng());
        org.junit.jupiter.api.Assertions.assertEquals("PaymentQr[redacted]", withImage.toString());
    }

    @Test
    void anEmptyImageIsTreatedAsNoImage() {
        PaymentQr qr = new PaymentQr(java.util.UUID.randomUUID(), 1, "00020101", null, 1500L, new byte[0]);

        org.junit.jupiter.api.Assertions.assertNull(qr.qrImagePng());
    }
}
