package com.jclinical.payments.domain.issuance.async;

import java.util.Optional;
import java.util.UUID;

/** Persistencia de los recibos de respuesta de Pey (append-only, unico por intent). */
public interface IssuanceReceiptStore {

    /** Resultado de guardar un recibo. */
    enum SaveResult {
        /** Guardado por primera vez. */
        SAVED,
        /** Ya existia el mismo recibo (mismo hash): no-op. */
        DUPLICATE,
        /** Ya existia un recibo con contenido distinto: conflicto, va a revision, jamas se reemplaza. */
        CONFLICT
    }

    SaveResult save(IssuanceReceipt receipt);

    Optional<IssuanceReceipt> find(UUID intentId);
}
