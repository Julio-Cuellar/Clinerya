package com.jclinical.payments.domain.digital;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Hechos del intent que necesita la politica de reenvio, leidos con el intent <b>bloqueado</b>
 * ({@code SELECT ... FOR UPDATE}) dentro de la transaccion de la accion. Lo implementa el frente A.
 */
public interface ResendFactsPort {

    /** Bloquea y lee; vacio si el intent no existe o es de otra clinica (nunca se distingue: 404). */
    Optional<ResendFacts> lockAndRead(UUID clinicId, UUID intentId);

    /**
     * @param status estado del intent ({@code ISSUED}, ...)
     * @param amountCents importe del intent en centavos
     * @param qrExpiresAt vencimiento del QR (UTC); {@code null} si no hay QR emitido
     * @param hasPayment {@code true} si hay transaccion, recibo pagado o webhook vinculado (no se reenvia un QR ya pagado)
     */
    record ResendFacts(UUID intentId, UUID clinicId, UUID requestId, String status, long amountCents,
                       Instant qrExpiresAt, boolean hasPayment) {}
}
