package com.jclinical.payments.domain.webhook;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;

/**
 * Verifica la firma de un webhook según Standard Webhooks (la que usa Pey):
 * {@code HMAC-SHA256(secreto, webhook-id + "." + webhook-timestamp + "." + cuerpo crudo)} en base64,
 * enviada como {@code v1,<firma>} en la cabecera {@code webhook-signature} (puede traer varias
 * separadas por espacio durante una rotación del secreto).
 *
 * <p>La firma se calcula sobre los bytes exactos recibidos y se compara en tiempo constante. El
 * {@code webhook-timestamp} debe caer dentro de la tolerancia en ambos sentidos para impedir que se
 * reproduzca una notificación vieja.
 */
public final class StandardWebhookSignature {

    private static final String SECRET_PREFIX = "whsec_";
    private static final String VERSION = "v1";
    private static final String HMAC = "HmacSHA256";

    private final byte[] key;
    private final long toleranceSeconds;

    public StandardWebhookSignature(String secret, long toleranceSeconds) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalArgumentException("El secreto del webhook de Pey es obligatorio");
        }
        if (toleranceSeconds <= 0) {
            throw new IllegalArgumentException("La tolerancia del webhook debe ser positiva");
        }
        String encoded = secret.strip();
        if (encoded.startsWith(SECRET_PREFIX)) {
            encoded = encoded.substring(SECRET_PREFIX.length());
        }
        try {
            this.key = Base64.getDecoder().decode(encoded);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("El secreto del webhook de Pey no es base64 valido");
        }
        if (key.length == 0) {
            throw new IllegalArgumentException("El secreto del webhook de Pey esta vacio");
        }
        this.toleranceSeconds = toleranceSeconds;
    }

    public SignatureCheck verify(String webhookId, String webhookTimestamp, String signatureHeader,
                                 byte[] rawBody, Instant now) {
        if (isBlank(webhookId) || isBlank(webhookTimestamp) || isBlank(signatureHeader) || rawBody == null) {
            return SignatureCheck.MISSING_HEADERS;
        }
        long sentAt;
        try {
            sentAt = Long.parseLong(webhookTimestamp.strip());
        } catch (NumberFormatException ex) {
            return SignatureCheck.STALE_TIMESTAMP;
        }
        if (Math.abs(now.getEpochSecond() - sentAt) > toleranceSeconds) {
            return SignatureCheck.STALE_TIMESTAMP;
        }
        byte[] expected = sign(webhookId, webhookTimestamp.strip(), rawBody);
        for (String candidate : signatureHeader.strip().split(" +")) {
            int comma = candidate.indexOf(',');
            if (comma < 0 || !VERSION.equals(candidate.substring(0, comma))) {
                continue;
            }
            byte[] received;
            try {
                received = Base64.getDecoder().decode(candidate.substring(comma + 1));
            } catch (IllegalArgumentException ex) {
                continue;
            }
            if (MessageDigest.isEqual(expected, received)) {
                return SignatureCheck.VALID;
            }
        }
        return SignatureCheck.BAD_SIGNATURE;
    }

    private byte[] sign(String webhookId, String webhookTimestamp, byte[] rawBody) {
        try {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(new SecretKeySpec(key, HMAC));
            mac.update((webhookId + "." + webhookTimestamp + ".").getBytes(StandardCharsets.UTF_8));
            return mac.doFinal(rawBody);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("HmacSHA256 no disponible", ex);
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
