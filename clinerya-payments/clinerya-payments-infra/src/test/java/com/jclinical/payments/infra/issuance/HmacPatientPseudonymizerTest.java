package com.jclinical.payments.infra.issuance;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** I9: el seudonimo del paciente es el HMAC del contrato antifraude v1.0; la llave nunca se imprime. */
class HmacPatientPseudonymizerTest {

    private static final String SECRET = "clinerya-antifraud-test-hmac-secret-v1";

    @Test
    void matchesTheContractVectorOfTheAntifraudReadme() {
        HmacPatientPseudonymizer pseudonymizer = new HmacPatientPseudonymizer(SECRET, "v1");

        assertEquals("d47fa2a6db32613347f906babf5a64373fce80dfb5e5741ab304c53822e46cd3",
                pseudonymizer.pseudonym(UUID.fromString("2c8e1a40-1111-4444-8888-1234567890ab"),
                        UUID.fromString("c4d5e6f7-4444-4444-8888-1234567890aa")));
        assertEquals("v1", pseudonymizer.keyId());
    }

    @Test
    void rejectsAnEmptyShortSecretOrABadKeyId() {
        assertThrows(IllegalArgumentException.class, () -> new HmacPatientPseudonymizer("", "v1"));
        assertThrows(IllegalArgumentException.class, () -> new HmacPatientPseudonymizer("corta", "v1"));
        assertThrows(IllegalArgumentException.class, () -> new HmacPatientPseudonymizer(SECRET, "kid con espacios"));
        assertThrows(IllegalArgumentException.class, () -> new HmacPatientPseudonymizer(SECRET, "x".repeat(51)));
    }

    @Test
    void anUnresolvedPlaceholderIsNotAcceptedAsASecret() {
        assertThrows(IllegalArgumentException.class,
                () -> new HmacPatientPseudonymizer("${app.payments.antifraud.patient-hmac-secret}", "v1"));
    }

    @Test
    void neverPrintsTheSecret() {
        assertFalse(new HmacPatientPseudonymizer(SECRET, "v1").toString().contains(SECRET));
    }
}
