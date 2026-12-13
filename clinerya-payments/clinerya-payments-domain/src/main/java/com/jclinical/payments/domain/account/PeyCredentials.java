package com.jclinical.payments.domain.account;

import com.jclinical.payments.domain.secret.PeyApiKey;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Credenciales de Pey de una clínica: la API key con la que Clinerya emite y consulta cobros a su nombre y el
 * secreto con el que Pey firma los webhooks de esa key (Pey da un secreto por API key). Ambos son opcionales:
 * una clínica puede guardar uno antes que el otro; sin API key no hay emisión y sin secreto no se acepta webhook.
 *
 * <p>Son secretos: el record nunca los imprime ({@link #toString()}), la API nunca los devuelve y en la base
 * viven cifrados (puerto {@link ClinicPeyCredentialsPort}). Instantes en UTC.
 *
 * @param clinicId clínica propietaria; id de correlación, sin FK (regla 1.6)
 * @param apiKey API key de Pey, o {@code null} si no está configurada
 * @param webhookSecret secreto Standard Webhooks ({@code whsec_...}) de esa key, o {@code null}
 * @param webhookKey clave aleatoria no adivinable que va en la URL pública del webhook de la clínica
 * @param connectionVerifiedAt última vez que una consulta de solo lectura confirmó la API key, o {@code null}
 * @param webhookVerifiedAt primera vez que llegó un webhook con firma válida, o {@code null}
 */
public record PeyCredentials(UUID clinicId, PeyApiKey apiKey, String webhookSecret, String webhookKey,
                             Instant connectionVerifiedAt, Instant webhookVerifiedAt) {

    public PeyCredentials {
        Objects.requireNonNull(clinicId, "La clínica es obligatoria");
        Objects.requireNonNull(webhookKey, "La clave del webhook es obligatoria");
        if (webhookKey.isBlank()) {
            throw new IllegalArgumentException("La clave del webhook no puede estar vacía");
        }
        if (webhookSecret != null && webhookSecret.isBlank()) {
            throw new IllegalArgumentException("El secreto del webhook no puede estar vacío");
        }
    }

    /** Clínica sin API key ni secreto, solo con su clave de URL. */
    public static PeyCredentials empty(UUID clinicId, String webhookKey) {
        return new PeyCredentials(clinicId, null, null, webhookKey, null, null);
    }

    public boolean hasApiKey() {
        return apiKey != null;
    }

    public boolean hasWebhookSecret() {
        return webhookSecret != null;
    }

    @Override
    public String toString() {
        return "PeyCredentials[clinicId=" + clinicId + ", apiKey=" + (hasApiKey() ? "configured" : "absent")
                + ", webhookSecret=" + (hasWebhookSecret() ? "configured" : "absent") + "]";
    }
}
