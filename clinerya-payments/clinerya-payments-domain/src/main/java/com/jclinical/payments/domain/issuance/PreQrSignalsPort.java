package com.jclinical.payments.domain.issuance;

import com.jclinical.payments.domain.fraud.FraudAssessmentPort.PreQrSignals;

import java.time.Instant;
import java.util.UUID;

/** Senales de actividad que exige el contrato PRE_QR, calculadas con los intents propios de Payments. */
public interface PreQrSignalsPort {

    /**
     * @param patientHmac seudonimo del paciente
     * @param intentId intent que se esta evaluando (se excluye del conteo)
     * @param now instante de referencia (UTC)
     */
    PreQrSignals signals(UUID clinicId, String patientHmac, UUID intentId, Instant now);
}
