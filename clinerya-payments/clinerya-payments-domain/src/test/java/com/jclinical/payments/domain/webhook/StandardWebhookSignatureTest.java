package com.jclinical.payments.domain.webhook;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Verificación Standard Webhooks (https://www.standardwebhooks.com). El vector de prueba es el de la
 * especificación: si cambia el algoritmo, esta prueba lo detecta.
 */
class StandardWebhookSignatureTest {

    private static final String SECRET = "whsec_MfKQ9r8GKYqrTwjUPD8ILPZIo2LaLaSw";
    private static final String ID = "msg_p5jXN8AQM9LWM0D4loKWxJek";
    private static final String TIMESTAMP = "1614265330";
    private static final byte[] BODY = "{\"test\": 2432232314}".getBytes(StandardCharsets.UTF_8);
    private static final String SIGNATURE = "v1,g0hM9SsE+OTPJTGt/tmIKtSyZlE3uFJELVlNIOLJ1OE=";
    private static final Instant NOW = Instant.ofEpochSecond(1614265330);

    private final StandardWebhookSignature verifier = new StandardWebhookSignature(SECRET, 300);

    @Test
    void theSpecificationVectorIsValid() {
        assertEquals(SignatureCheck.VALID, verifier.verify(ID, TIMESTAMP, SIGNATURE, BODY, NOW));
    }

    @Test
    void anyOfSeveralSignaturesMayMatchDuringASecretRotation() {
        String header = "v1,c29tZXRoaW5nIGVsc2U= " + SIGNATURE;

        assertEquals(SignatureCheck.VALID, verifier.verify(ID, TIMESTAMP, header, BODY, NOW));
    }

    @Test
    void aSingleChangedByteInvalidatesTheSignature() {
        byte[] tampered = "{\"test\": 2432232315}".getBytes(StandardCharsets.UTF_8);

        assertEquals(SignatureCheck.BAD_SIGNATURE, verifier.verify(ID, TIMESTAMP, SIGNATURE, tampered, NOW));
        assertEquals(SignatureCheck.BAD_SIGNATURE, verifier.verify("msg_otro", TIMESTAMP, SIGNATURE, BODY, NOW));
    }

    @Test
    void unknownVersionsAndGarbageAreRejected() {
        assertEquals(SignatureCheck.BAD_SIGNATURE,
                verifier.verify(ID, TIMESTAMP, "v2,g0hM9SsE+OTPJTGt/tmIKtSyZlE3uFJELVlNIOLJ1OE=", BODY, NOW));
        assertEquals(SignatureCheck.BAD_SIGNATURE, verifier.verify(ID, TIMESTAMP, "v1,%%%no-base64", BODY, NOW));
        assertEquals(SignatureCheck.BAD_SIGNATURE, verifier.verify(ID, TIMESTAMP, "basura", BODY, NOW));
    }

    @Test
    void timestampsOutsideTheToleranceAreRejectedInBothDirections() {
        assertEquals(SignatureCheck.STALE_TIMESTAMP,
                verifier.verify(ID, TIMESTAMP, SIGNATURE, BODY, NOW.plusSeconds(301)));
        assertEquals(SignatureCheck.STALE_TIMESTAMP,
                verifier.verify(ID, TIMESTAMP, SIGNATURE, BODY, NOW.minusSeconds(301)));
        assertEquals(SignatureCheck.VALID, verifier.verify(ID, TIMESTAMP, SIGNATURE, BODY, NOW.plusSeconds(300)));
        assertEquals(SignatureCheck.STALE_TIMESTAMP, verifier.verify(ID, "no-es-numero", SIGNATURE, BODY, NOW));
    }

    @Test
    void missingHeadersAreReportedApart() {
        assertEquals(SignatureCheck.MISSING_HEADERS, verifier.verify(null, TIMESTAMP, SIGNATURE, BODY, NOW));
        assertEquals(SignatureCheck.MISSING_HEADERS, verifier.verify(ID, " ", SIGNATURE, BODY, NOW));
        assertEquals(SignatureCheck.MISSING_HEADERS, verifier.verify(ID, TIMESTAMP, null, BODY, NOW));
    }

    @Test
    void aSecretWithoutThePrefixOrNotBase64IsAConfigurationError() {
        assertThrows(IllegalArgumentException.class, () -> new StandardWebhookSignature("whsec_%%%", 300));
        assertThrows(IllegalArgumentException.class, () -> new StandardWebhookSignature(" ", 300));
        assertThrows(IllegalArgumentException.class, () -> new StandardWebhookSignature(SECRET, 0));
        // Sin prefijo se acepta la llave base64 tal cual.
        assertEquals(SignatureCheck.VALID, new StandardWebhookSignature("MfKQ9r8GKYqrTwjUPD8ILPZIo2LaLaSw", 300)
                .verify(ID, TIMESTAMP, SIGNATURE, BODY, NOW));
    }
}
