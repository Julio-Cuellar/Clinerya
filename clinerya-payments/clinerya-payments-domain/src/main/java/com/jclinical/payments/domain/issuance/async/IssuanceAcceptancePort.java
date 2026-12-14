package com.jclinical.payments.domain.issuance.async;

import com.jclinical.payments.domain.issuance.IssuanceCommand;
import com.jclinical.payments.domain.issuance.IssuanceReport;

/**
 * Entrada del intake (listeners de RabbitMQ) a la emision asincrona. En <b>una sola transaccion corta</b>: reclama el
 * comando ({@code consumed_commands}), crea el intent {@code QUEUED}, inserta el trabajo reservando cupo y publica
 * {@code payment.codi.queued} por outbox. Nunca llama a Pey ni a Agenda. El listener hace ACK despues de que
 * {@code accept} retorna.
 */
public interface IssuanceAcceptancePort {

    /**
     * @return el reporte (replays devuelven el mismo resultado sin crear otro intent/trabajo)
     * @throws IssuanceCapacityExceededException si no hay cupo (nada persistido)
     * @throws IllegalStateException si falta un dato que solo Automation tiene (nada persistido; el listener reintenta)
     */
    IssuanceReport accept(IssuanceCommand command);
}
