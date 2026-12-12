package com.jclinical.payments.domain.pey;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class PeyClientContractTest {
    @Test
    void requestUsesIntentAsStableIdempotencyKeyAndCentAmounts() {
        UUID intentId = UUID.randomUUID();
        PeyChargeRequest request = new PeyChargeRequest(intentId, 1L, PeyChargeMode.QR);
        assertEquals(intentId.toString(), request.idempotencyKey());
        assertEquals(1L, request.amountCents());
        assertThrows(IllegalArgumentException.class, () -> new PeyChargeRequest(intentId, 0, PeyChargeMode.PUSH));
    }

    @Test
    void resultsSeparateAcceptedRejectedAndUnknownAndLookupCertainty() {
        assertInstanceOf(PeyChargeResult.Accepted.class,
                new PeyChargeResult.Accepted(new PeyCharge("ref", "charge", 1L, null, null)));
        assertInstanceOf(PeyChargeResult.Rejected.class, new PeyChargeResult.Rejected("DECLINED"));
        assertInstanceOf(PeyChargeResult.Unknown.class, new PeyChargeResult.Unknown());
        assertInstanceOf(PeyChargeLookupResult.ConclusiveNotFound.class, new PeyChargeLookupResult.ConclusiveNotFound());
        assertInstanceOf(PeyChargeLookupResult.Inconclusive.class, new PeyChargeLookupResult.Inconclusive());
    }
}
