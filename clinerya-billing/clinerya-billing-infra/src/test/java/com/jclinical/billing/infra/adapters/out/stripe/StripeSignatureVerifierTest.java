package com.jclinical.billing.infra.adapters.out.stripe;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.stripe.net.Webhook;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class StripeSignatureVerifierTest {

    private static final String SECRET = "whsec_test_secret";
    private static final String PAYLOAD = "{\"id\":\"evt_1\",\"type\":\"invoice.paid\"}";

    private final StripeSignatureVerifier verifier = new StripeSignatureVerifier(SECRET);

    private static String header(String payload, String secret, long timestamp) throws Exception {
        return Webhook.Signature.generateSignatureHeader(payload, secret, timestamp);
    }

    @Test
    void acceptsAValidSignatureOverTheRawBody() throws Exception {
        assertTrue(verifier.verify(PAYLOAD, header(PAYLOAD, SECRET, Instant.now().getEpochSecond())));
    }

    @Test
    void rejectsABodyThatWasModifiedAfterSigning() throws Exception {
        String signature = header(PAYLOAD, SECRET, Instant.now().getEpochSecond());
        assertFalse(verifier.verify(PAYLOAD.replace("invoice.paid", "invoice.voided"), signature));
    }

    @Test
    void rejectsASignatureMadeWithAnotherSecret() throws Exception {
        assertFalse(verifier.verify(PAYLOAD, header(PAYLOAD, "whsec_other", Instant.now().getEpochSecond())));
    }

    @Test
    void rejectsOldSignaturesToBlockReplays() throws Exception {
        long tenMinutesAgo = Instant.now().getEpochSecond() - 600;
        assertFalse(verifier.verify(PAYLOAD, header(PAYLOAD, SECRET, tenMinutesAgo)));
    }

    @Test
    void rejectsMissingOrMalformedHeaders() {
        assertFalse(verifier.verify(PAYLOAD, null));
        assertFalse(verifier.verify(PAYLOAD, ""));
        assertFalse(verifier.verify(PAYLOAD, "garbage"));
    }

    @Test
    void refusesToVerifyWhenTheSecretIsNotConfigured() {
        assertThrows(IllegalStateException.class, () -> new StripeSignatureVerifier("").verify(PAYLOAD, "t=1,v1=x"));
    }
}
