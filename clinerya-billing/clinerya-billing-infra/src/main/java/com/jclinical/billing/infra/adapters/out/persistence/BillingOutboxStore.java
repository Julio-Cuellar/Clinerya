package com.jclinical.billing.infra.adapters.out.persistence;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Lado de lectura de la bandeja de salida que usa el despachador. */
public interface BillingOutboxStore {

    /** Toma, bloqueando las filas, los eventos vencidos más antiguos; otro nodo no los verá. */
    List<BillingOutboxRow> claimDue(int limit, Instant now);

    void markPublished(UUID id, Instant at);

    void markFailed(UUID id, String error, Instant nextAttemptAt);

    /** Aparta un evento que no se puede leer para que no frene a los demás. */
    void markDead(UUID id, String error);

    /** @return cuántos eventos ya publicados se borraron */
    int purgePublishedBefore(Instant cutoff);
}
