package com.jclinical.payments.domain.pey;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class PeyClientContractTest {
    private static final UUID INTENT = UUID.randomUUID();

    private static PeyChargeRequest qr(long cents) {
        return new PeyChargeRequest(INTENT, cents, PeyChargeMode.QR, "01ACCOUNT", "Consulta", 600, null);
    }

    private static PeyChargeRequest push(String phone) {
        return new PeyChargeRequest(INTENT, 100, PeyChargeMode.PUSH, "01ACCOUNT", "Consulta", 360, phone);
    }

    @Test
    void qrRequestKeepsCentsAndHasNoPhone() {
        PeyChargeRequest request = qr(1L);
        assertEquals(1L, request.amountCents());
        assertEquals(INTENT, request.intentId());
        assertNull(request.phoneNumber());
    }

    @Test
    void requestRejectsInvalidAmountConceptAndExpiration() {
        assertThrows(IllegalArgumentException.class, () -> qr(0));
        assertThrows(IllegalArgumentException.class, () -> qr(-5));
        assertThrows(IllegalArgumentException.class,
                () -> new PeyChargeRequest(INTENT, 1, PeyChargeMode.QR, "01A", " ", 600, null));
        assertThrows(IllegalArgumentException.class,
                () -> new PeyChargeRequest(INTENT, 1, PeyChargeMode.QR, "01A", null, 600, null));
        assertThrows(IllegalArgumentException.class,
                () -> new PeyChargeRequest(INTENT, 1, PeyChargeMode.QR, "01A", "x".repeat(41), 600, null));
        assertDoesNotThrow(() -> new PeyChargeRequest(INTENT, 1, PeyChargeMode.QR, "01A", "x".repeat(40), 600, null));
    }

    @Test
    void expirationBelow360OrZeroIsForbidden() {
        assertThrows(IllegalArgumentException.class,
                () -> new PeyChargeRequest(INTENT, 1, PeyChargeMode.QR, "01A", "c", 0, null));
        assertThrows(IllegalArgumentException.class,
                () -> new PeyChargeRequest(INTENT, 1, PeyChargeMode.QR, "01A", "c", 359, null));
        assertDoesNotThrow(() -> new PeyChargeRequest(INTENT, 1, PeyChargeMode.QR, "01A", "c", 360, null));
    }

    @Test
    void nullMandatoryFieldsAndBlankBankAccountAreRejected() {
        assertThrows(NullPointerException.class,
                () -> new PeyChargeRequest(null, 1, PeyChargeMode.QR, "01A", "c", 600, null));
        assertThrows(NullPointerException.class,
                () -> new PeyChargeRequest(INTENT, 1, null, "01A", "c", 600, null));
        assertThrows(IllegalArgumentException.class,
                () -> new PeyChargeRequest(INTENT, 1, PeyChargeMode.QR, " ", "c", 600, null));
    }

    @Test
    void pushRequiresTenDigitPhoneAndQrForbidsIt() {
        assertDoesNotThrow(() -> push("5512345678"));
        assertThrows(IllegalArgumentException.class, () -> push(null));
        assertThrows(IllegalArgumentException.class, () -> push("551234567"));
        assertThrows(IllegalArgumentException.class, () -> push("55123456789"));
        assertThrows(IllegalArgumentException.class, () -> push("55123abcde"));
        assertThrows(IllegalArgumentException.class,
                () -> new PeyChargeRequest(INTENT, 1, PeyChargeMode.QR, "01A", "c", 600, "5512345678"));
    }

    @Test
    void pushAmountCannotExceedOneMillionPesos() {
        assertDoesNotThrow(() -> new PeyChargeRequest(INTENT, 100_000_000L, PeyChargeMode.PUSH, "01A", "c", 360, "5512345678"));
        assertThrows(IllegalArgumentException.class,
                () -> new PeyChargeRequest(INTENT, 100_000_001L, PeyChargeMode.PUSH, "01A", "c", 360, "5512345678"));
    }

    @Test
    void requestToStringDoesNotLeakPhoneNumber() {
        assertFalse(push("5512345678").toString().contains("5512345678"));
    }

    @Test
    void chargeValidatesRequiredFields() {
        assertThrows(IllegalArgumentException.class, () -> new PeyCharge(" ", "c", 1, null, null));
        assertThrows(IllegalArgumentException.class, () -> new PeyCharge("r", null, 1, null, null));
        assertThrows(IllegalArgumentException.class, () -> new PeyCharge("r", "c", -1, null, null));
        // 0 = monto desconocido en una consulta (QR cuyo pagador captura el monto)
        assertDoesNotThrow(() -> new PeyCharge("r", "c", 0, null, null));
    }

    @Test
    void paymentValidatesFields() {
        assertThrows(IllegalArgumentException.class, () -> new PeyPayment(" ", 1, Instant.EPOCH));
        assertThrows(IllegalArgumentException.class, () -> new PeyPayment("t", 0, Instant.EPOCH));
        assertThrows(NullPointerException.class, () -> new PeyPayment("t", 1, null));
    }

    @Test
    void resultsSeparateAcceptedRejectedAndUnknownAndLookupCertainty() {
        PeyCharge charge = new PeyCharge("ref", "charge", 1L, null, null);
        assertInstanceOf(PeyChargeResult.Accepted.class, new PeyChargeResult.Accepted(charge));
        assertInstanceOf(PeyChargeResult.Rejected.class, new PeyChargeResult.Rejected("DECLINED"));
        assertInstanceOf(PeyChargeResult.Unknown.class, new PeyChargeResult.Unknown());
        assertInstanceOf(PeyChargeLookupResult.ConclusiveNotFound.class, new PeyChargeLookupResult.ConclusiveNotFound());
        assertInstanceOf(PeyChargeLookupResult.Inconclusive.class, new PeyChargeLookupResult.Inconclusive());
        PeyChargeLookupResult.Found found = new PeyChargeLookupResult.Found(charge, List.of());
        assertTrue(found.payments().isEmpty());
        assertThrows(NullPointerException.class, () -> new PeyChargeLookupResult.Found(charge, null));
    }
}
