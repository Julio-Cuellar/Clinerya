package com.jclinical.payments.domain.webhook;

import java.util.Optional;
import java.util.UUID;

/** Búsqueda y enlace del intent de un webhook (B8). Sin bloqueos: el bloqueo del intent es el último (§6.1). */
public interface IntentLinkPort {

    /** @return el intent cuyo {@code pey_charge_id} es {@code chargeId} (el cobro identifica a un solo intent). */
    Optional<UUID> findIdByChargeId(String chargeId);

    boolean exists(UUID intentId);

    /**
     * Guarda el {@code pey_charge_id} de un intent que no lo tenía ({@code UNKNOWN}: la respuesta de emisión
     * se perdió y el webhook trae el cobro). {@code UPDATE … WHERE pey_charge_id IS NULL}: nunca reemplaza uno
     * existente.
     *
     * @return {@code true} si actualizó exactamente 1 fila
     */
    boolean bindChargeId(UUID intentId, String chargeId);
}
