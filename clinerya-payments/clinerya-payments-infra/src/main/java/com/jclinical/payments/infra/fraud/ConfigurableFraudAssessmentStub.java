package com.jclinical.payments.infra.fraud;

import com.jclinical.payments.domain.fraud.FraudAssessmentPort;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

/** Deterministic test-profile implementation; decision is supplied explicitly by the test. */
public final class ConfigurableFraudAssessmentStub implements FraudAssessmentPort {
    private final Decision decision;
    public ConfigurableFraudAssessmentStub(Decision decision) { this.decision = decision; }
    @Override public PreQrResponse assessPreQr(PreQrRequest request) {
        return new PreQrResponse("1.0", UUID.nameUUIDFromBytes((request.requestId()+":stub").getBytes()),
                request.requestId(), request.paymentIntentId(), "PRE_QR", decision,
                decision == Decision.ALLOW ? 0 : 100, "v1.0.0", List.of(), OffsetDateTime.now(ZoneOffset.UTC));
    }
}
