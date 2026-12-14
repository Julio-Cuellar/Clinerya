package com.jclinical.automation.domain.ports.out;

import com.jclinical.automation.domain.model.PaymentProgressPhase;
import java.time.Instant;
import java.util.UUID;

/** Estado durable de progreso ordenado por {@code (intentId, attemptNumber)}. */
public interface PaymentProgressPort {
    /** Adopta la fase si no existe o si la fase actual sigue siendo QUEUED; terminal nunca retrocede. */
    boolean advance(UUID intentId, int attemptNumber, UUID requestId, PaymentProgressPhase phase, Instant deadline);
    boolean isCurrentQueued(UUID intentId, int attemptNumber, Instant now);

    /** Comprueba la fase ISSUED sin cambiarla; se exige antes de reenviar un QR. */
    boolean isCurrentIssued(UUID intentId, int attemptNumber);
}
