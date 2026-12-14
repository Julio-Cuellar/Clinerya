package com.jclinical.payments.domain.account;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistencia de las credenciales de Pey por clínica ({@code payments.clinic_pey_credentials}, cifradas). Una fila
 * por clínica. Ningún método devuelve ni registra secretos fuera de {@link PeyCredentials}.
 */
public interface ClinicPeyCredentialsPort {

    /** @return las credenciales de la clínica, o vacío si nunca guardó ninguna */
    Optional<PeyCredentials> findByClinic(UUID clinicId);

    /**
     * Resuelve la clínica a la que pertenece la URL pública del webhook.
     *
     * @return las credenciales cuya {@code webhookKey} coincide exactamente, o vacío
     */
    Optional<PeyCredentials> findByWebhookKey(String webhookKey);

    /**
     * Crea o reemplaza las credenciales de la clínica (upsert por {@code clinicId}); lo que no viene (secreto
     * {@code null}) se borra. Idempotente. Efecto: escribe una fila; no llama a Pey.
     *
     * @param updatedBy usuario que hizo el cambio (auditoría)
     * @throws DuplicatePeyApiKeyException si la misma API key ya pertenece a otra clínica
     */
    void save(PeyCredentials credentials, UUID updatedBy);

    /** Registra que la API key fue confirmada contra Pey en {@code at} (UTC). No-op si la clínica no tiene fila. */
    void markConnectionVerified(UUID clinicId, Instant at);

    /** Registra que llegó un webhook con firma válida en {@code at} (UTC), solo la primera vez. */
    void markWebhookVerified(UUID clinicId, Instant at);
}
