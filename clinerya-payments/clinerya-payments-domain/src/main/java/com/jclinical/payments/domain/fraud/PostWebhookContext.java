package com.jclinical.payments.domain.fraud;

import java.util.Objects;

/**
 * Lo que el evento {@code fraud.assessment.requested} necesita del intent y de su historial, y que no está en la
 * bandeja: canal, seudónimo del paciente y señales. {@code patientHmac} es dato seudonimizado (I9), nunca el
 * identificador del paciente.
 */
public record PostWebhookContext(FraudAssessmentPort.Channel channel, String patientHmac,
                                 FraudAssessmentPort.PostSignals signals) {

    public PostWebhookContext {
        Objects.requireNonNull(channel, "channel");
        if (patientHmac == null || !patientHmac.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("patientHmac debe ser HMAC-SHA256 en hexadecimal minúsculas");
        }
        Objects.requireNonNull(signals, "signals");
    }
}
