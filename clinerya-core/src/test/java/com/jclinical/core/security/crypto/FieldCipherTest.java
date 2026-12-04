package com.jclinical.core.security.crypto;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.security.MessageDigest;
import java.util.Base64;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

class FieldCipherTest {

    @Test
    void encryptsWithAuthenticatedGcmAndPreservesNullAndEmptyValues() {
        FieldCipher cipher = FieldCipher.fromConfiguration("test-passphrase", null);

        String encrypted = cipher.encrypt("dato clínico confidencial");

        assertTrue(encrypted.startsWith(FieldCipher.PREFIX_V2));
        assertEquals("dato clínico confidencial", cipher.decrypt(encrypted));
        assertNotEquals(encrypted, cipher.encrypt("dato clínico confidencial"));
        assertNull(cipher.encrypt(null));
        assertEquals("", cipher.encrypt(""));
        assertNull(cipher.decrypt(null));
        assertEquals("", cipher.decrypt(""));
    }

    @Test
    void countsPlaintextReadsAndRejectsMalformedEncryptedPayloads() {
        FieldCipher cipher = FieldCipher.fromConfiguration("test-passphrase", null);

        assertEquals("dato legacy", cipher.decrypt("dato legacy"));
        assertEquals(1, cipher.getPlaintextReads());
        assertThrows(FieldCryptoException.class,
                () -> cipher.decrypt(FieldCipher.PREFIX_V2 + "not-base64!"));
        assertThrows(FieldCryptoException.class,
                () -> cipher.decrypt(FieldCipher.PREFIX_V2 + "AQID"));
        assertThrows(FieldCryptoException.class,
                () -> cipher.decrypt(FieldCipher.PREFIX_V1 + "bad"));
        assertThrows(FieldCryptoException.class,
                () -> cipher.decrypt(FieldCipher.PREFIX_LEGACY + "bad"));
    }

    @Test
    void readsV1GcmAndLegacyCbcValues() throws Exception {
        String passphrase = "legacy-compatible-passphrase";
        byte[] rawKey = Arrays.copyOf(passphrase.getBytes(StandardCharsets.UTF_8), 32);
        SecretKeySpec v1Key = new SecretKeySpec(rawKey, "AES");
        FieldCipher cipher = FieldCipher.fromConfiguration(passphrase, null);

        byte[] gcmIv = new byte[12];
        Arrays.fill(gcmIv, (byte) 7);
        Cipher gcm = Cipher.getInstance("AES/GCM/NoPadding");
        gcm.init(Cipher.ENCRYPT_MODE, v1Key, new GCMParameterSpec(128, gcmIv));
        byte[] gcmCiphertext = gcm.doFinal("v1 stored value".getBytes(StandardCharsets.UTF_8));
        byte[] gcmPayload = new byte[gcmIv.length + gcmCiphertext.length];
        System.arraycopy(gcmIv, 0, gcmPayload, 0, gcmIv.length);
        System.arraycopy(gcmCiphertext, 0, gcmPayload, gcmIv.length, gcmCiphertext.length);
        assertEquals("v1 stored value", cipher.decrypt(FieldCipher.PREFIX_V1
                + Base64.getEncoder().encodeToString(gcmPayload)));

        byte[] legacyIv = MessageDigest.getInstance("MD5").digest(v1Key.getEncoded());
        Cipher legacy = Cipher.getInstance("AES/CBC/PKCS5Padding");
        legacy.init(Cipher.ENCRYPT_MODE, v1Key, new IvParameterSpec(legacyIv));
        byte[] legacyCiphertext = legacy.doFinal("legacy stored value".getBytes(StandardCharsets.UTF_8));
        assertEquals("legacy stored value", cipher.decrypt(FieldCipher.PREFIX_LEGACY
                + Base64.getEncoder().encodeToString(legacyCiphertext)));
    }

    @Test
    void requiresANonblankPassphrase() {
        assertThrows(FieldCryptoException.class, () -> FieldCipher.fromConfiguration(null, null));
        assertThrows(FieldCryptoException.class, () -> FieldCipher.fromConfiguration("  ", null));
    }

    @Test
    void persistsKeyMaterialAndCanReadPreviouslyEncryptedValues(@TempDir Path keyStore) throws Exception {
        FieldCipher firstInstance = FieldCipher.fromConfiguration("test-passphrase", keyStore);
        String encrypted = firstInstance.encrypt("persisted secret");

        assertTrue(Files.exists(keyStore.resolve(".field-key")));
        FieldCipher secondInstance = FieldCipher.fromConfiguration("test-passphrase", keyStore);
        assertEquals("persisted secret", secondInstance.decrypt(encrypted));
        assertTrue(Files.size(keyStore.resolve(".field-key")) > 0);
    }

    @Test
    void rejectsCiphertextWhenPassphraseDoesNotMatch() {
        String encrypted = FieldCipher.fromConfiguration("first-passphrase", null).encrypt("private value");

        assertThrows(FieldCryptoException.class,
                () -> FieldCipher.fromConfiguration("different-passphrase", null).decrypt(encrypted));
    }
}
