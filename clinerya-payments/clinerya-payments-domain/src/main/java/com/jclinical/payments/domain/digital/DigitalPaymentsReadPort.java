package com.jclinical.payments.domain.digital;

import java.util.Optional;
import java.util.UUID;

/**
 * Lectura (JDBC) de «Pagos digitales». TODA consulta lleva {@code clinic_id}: un intent de otra clínica «no existe».
 * Jamás devuelve {@code qr_payload}, {@code raw_body} de webhooks, clave de Pey ni el chargeId completo.
 */
public interface DigitalPaymentsReadPort {

    /** Lista paginada de la clínica, orden {@code created_at DESC, id}. */
    DigitalPaymentsPage list(UUID clinicId, DigitalPaymentsFilter filter);

    /** Contadores de la clínica. */
    DigitalPaymentsSummary summary(UUID clinicId);

    /** Detalle del intent de la clínica, o vacío si no existe o es de otra clínica. */
    Optional<DigitalPaymentDetailData> detail(UUID clinicId, UUID intentId);
}
