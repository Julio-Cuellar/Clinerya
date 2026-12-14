package com.jclinical.payments.domain.issuance;

import java.util.UUID;

/**
 * Seudonimo del paciente para el antifraude: HMAC-SHA256 de {@code clinicId:patientId} con una llave versionada que
 * solo existe en Payments (I9).
 */
public interface PatientPseudonymizer {

    /** @return 64 caracteres hexadecimales en minusculas */
    String pseudonym(UUID clinicId, UUID patientId);

    /** @return version de la llave ({@code patient_hmac_kid}) */
    String keyId();
}
