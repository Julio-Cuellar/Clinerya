package com.jclinical.integrations.infra.adapters.out.google;

import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class HmacStateCodecTest {

    private static final String SECRET = "test-secret-that-is-long-enough-for-hmac";

    @Test
    void roundTripsClinicStaffAndImportPreference() {
        UUID clinicId = UUID.randomUUID();
        UUID staffId = UUID.randomUUID();
        HmacStateCodec codec = new HmacStateCodec(SECRET);

        var decoded = codec.decode(codec.encode(clinicId, staffId, true));

        assertEquals(clinicId, decoded.clinicId());
        assertEquals(staffId, decoded.staffId());
        assertEquals(true, decoded.importPastEvents());
        assertEquals(false, codec.decode(codec.encode(clinicId, staffId, false)).importPastEvents());
    }

    @Test
    void rejectsMissingSeparatorInvalidSignatureAndMalformedPayloads() {
        HmacStateCodec codec = new HmacStateCodec(SECRET);
        assertThrows(IllegalArgumentException.class, () -> codec.decode("missing-separator"));
        String valid = codec.encode(UUID.randomUUID(), UUID.randomUUID(), false);
        assertThrows(IllegalArgumentException.class, () -> codec.decode(valid + "tampered"));
        assertThrows(IllegalArgumentException.class, () -> codec.decode(signed("bad:payload", SECRET)));
        assertThrows(IllegalArgumentException.class, () -> codec.decode(signed("not-a-uuid:also-not-uuid:true:"
                + Instant.now().toEpochMilli(), SECRET)));
        assertEquals(false, codec.decode(signed(UUID.randomUUID() + ":"
                + UUID.randomUUID() + ":not-boolean:" + Instant.now().toEpochMilli(), SECRET)).importPastEvents());
    }

    @Test
    void rejectsExpiredSignedStateAndStateFromDifferentSecret() {
        HmacStateCodec codec = new HmacStateCodec(SECRET);
        String expired = UUID.randomUUID() + ":" + UUID.randomUUID() + ":true:"
                + (Instant.now().toEpochMilli() - 16 * 60 * 1000L);
        assertThrows(IllegalArgumentException.class, () -> codec.decode(signed(expired, SECRET)));

        String state = new HmacStateCodec("another-secret-with-sufficient-length").encode(
                UUID.randomUUID(), UUID.randomUUID(), true);
        assertThrows(IllegalArgumentException.class, () -> codec.decode(state));
    }

    private String signed(String payload, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String signature = Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
            String encoded = Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(payload.getBytes(StandardCharsets.UTF_8));
            return encoded + "." + signature;
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }
}
