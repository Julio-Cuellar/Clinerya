package com.jclinical.payments.domain.fraud;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.UUID;

/** Computes the contract pseudonym; callers must supply a versioned secret held only in Payments. */
public final class PatientHmac {
    private PatientHmac() { }
    /** HMAC-SHA256 over {@code clinicId:patientId} UTF-8, lowercase hex; never logs identifiers or key. */
    public static String calculate(String secret, UUID clinicId, UUID patientId) {
        try {
            Mac mac=Mac.getInstance("HmacSHA256"); mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8),"HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal((clinicId+":"+patientId).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ignored) { throw new IllegalStateException("Unable to calculate antifraud pseudonym"); }
    }
}
