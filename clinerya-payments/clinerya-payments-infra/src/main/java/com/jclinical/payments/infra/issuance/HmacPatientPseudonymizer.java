package com.jclinical.payments.infra.issuance;

import com.jclinical.payments.domain.fraud.PatientHmac;
import com.jclinical.payments.domain.issuance.PatientPseudonymizer;

import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Seudonimo del paciente para el motor antifraude (I9, contrato v1.0): HMAC-SHA256 de {@code clinicId:patientId} con
 * una llave que solo conoce Payments. La llave y su version ({@code kid}) vienen de configuracion; nunca se imprimen.
 */
public class HmacPatientPseudonymizer implements PatientPseudonymizer {

    /** Largo minimo de la llave: una llave corta no es un secreto. */
    static final int MIN_SECRET_LENGTH = 16;
    private static final Pattern KEY_ID = Pattern.compile("^[A-Za-z0-9._-]{1,50}$");

    private final String secret;
    private final String keyId;

    public HmacPatientPseudonymizer(String secret, String keyId) {
        if (secret == null || secret.strip().length() < MIN_SECRET_LENGTH || secret.contains("${")) {
            throw new IllegalArgumentException("El secreto del seudonimo del paciente es obligatorio (minimo "
                    + MIN_SECRET_LENGTH + " caracteres, sin marcadores sin resolver)");
        }
        if (keyId == null || !KEY_ID.matcher(keyId).matches()) {
            throw new IllegalArgumentException("La version de la llave del seudonimo debe ser alfanumerica (1 a 50 caracteres)");
        }
        this.secret = secret;
        this.keyId = keyId;
    }

    @Override
    public String pseudonym(UUID clinicId, UUID patientId) {
        return PatientHmac.calculate(secret, Objects.requireNonNull(clinicId, "clinicId"),
                Objects.requireNonNull(patientId, "patientId"));
    }

    @Override
    public String keyId() {
        return keyId;
    }

    @Override
    public String toString() {
        return "HmacPatientPseudonymizer[kid=" + keyId + "]";
    }
}
