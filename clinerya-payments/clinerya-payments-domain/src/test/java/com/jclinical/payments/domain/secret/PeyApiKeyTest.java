package com.jclinical.payments.domain.secret;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PeyApiKeyTest {

    @Test
    void theKeyNeverAppearsWhenPrinted() {
        PeyApiKey key = PeyApiKey.of("sk_live_secreto_1234");

        assertFalse(key.toString().contains("secreto"));
        assertEquals("PeyApiKey[****1234]", key.toString());
        assertEquals("PeyApiKey[****1234]", String.valueOf(key));
    }

    @Test
    void revealReturnsTheSecretForThePeyCall() {
        assertEquals("sk_live_secreto_1234", PeyApiKey.of("sk_live_secreto_1234").reveal());
    }

    @Test
    void aShortKeyIsFullyMasked() {
        assertEquals("****", PeyApiKey.of("abcd").hint());
    }

    @Test
    void anEmptyOrPaddedKeyIsRejected() {
        assertThrows(NullPointerException.class, () -> PeyApiKey.of(null));
        assertThrows(IllegalArgumentException.class, () -> PeyApiKey.of("   "));
        assertThrows(IllegalArgumentException.class, () -> PeyApiKey.of(" sk_live_1234"));
    }

    @Test
    void twoKeysAreEqualOnlyWithTheSameValue() {
        assertEquals(PeyApiKey.of("sk_1234"), PeyApiKey.of("sk_1234"));
        assertEquals(PeyApiKey.of("sk_1234").hashCode(), PeyApiKey.of("sk_1234").hashCode());
        assertNotEquals(PeyApiKey.of("sk_1234"), PeyApiKey.of("sk_1235"));
        assertNotEquals(PeyApiKey.of("sk_1234"), "sk_1234");
    }
}
