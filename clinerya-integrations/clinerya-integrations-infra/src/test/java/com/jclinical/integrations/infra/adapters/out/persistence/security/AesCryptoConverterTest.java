package com.jclinical.integrations.infra.adapters.out.persistence.security;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AesCryptoConverterTest {

    @Test
    void encryptsAndDecryptsValuesAndPassesNullOrEmptyThrough() {
        AesCryptoConverter converter = new AesCryptoConverter("integration-test-key", "");
        String encrypted = converter.convertToDatabaseColumn("refresh-token-ñ");
        assertNotEquals("refresh-token-ñ", encrypted);
        assertEquals("refresh-token-ñ", converter.convertToEntityAttribute(encrypted));
        assertNull(converter.convertToDatabaseColumn(null));
        assertNull(converter.convertToEntityAttribute(null));
        assertEquals("", converter.convertToDatabaseColumn(""));
        assertEquals("", converter.convertToEntityAttribute(""));
    }

    @Test
    void refusesToStartWithoutEncryptionKeyAndRejectsTamperedCiphertext() {
        assertThrows(RuntimeException.class, () -> new AesCryptoConverter(" ", null));
        AesCryptoConverter converter = new AesCryptoConverter("integration-test-key", null);
        String encrypted = converter.convertToDatabaseColumn("secret");
        assertThrows(RuntimeException.class, () -> converter.convertToEntityAttribute(encrypted + "tampered"));
    }
}
