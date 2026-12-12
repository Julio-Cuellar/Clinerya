package com.jclinical.payments.domain.refund;

import com.jclinical.payments.domain.ledger.PaymentLedgerPort;
import com.jclinical.payments.domain.ledger.PaymentTransaction;
import com.jclinical.payments.domain.review.CaseActor;
import com.jclinical.payments.domain.tx.Atomic;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Reembolsos manuales de transacciones liquidadas (D-6: Pey no devuelve por API, la clínica lo hace
 * fuera y aquí se registra). Montos en centavos. Reglas:
 * <ul>
 *   <li>Solo un administrador registra o cambia un reembolso.</li>
 *   <li>La llave idempotente es única: la misma llave con los mismos datos devuelve el reembolso
 *       existente; con otros datos, falla ({@link RefundIdempotencyConflictException}).</li>
 *   <li>Lo devuelto acumulado (sin contar los {@code FAILED}) nunca excede el cobro de la
 *       transacción; el tope se comprueba con la fila de la transacción bloqueada.</li>
 *   <li>{@code REQUESTED → COMPLETED} exige referencia externa; {@code REQUESTED → FAILED} libera el monto.</li>
 * </ul>
 */
public class RefundService {

    private final PaymentRefundPort refunds;
    private final PaymentLedgerPort ledger;
    private final Atomic atomic;
    private final Clock clock;
    private final Supplier<UUID> ids;

    public RefundService(PaymentRefundPort refunds, PaymentLedgerPort ledger, Atomic atomic, Clock clock,
                         Supplier<UUID> ids) {
        this.refunds = refunds;
        this.ledger = ledger;
        this.atomic = atomic;
        this.clock = clock;
        this.ids = ids;
    }

    /** Variante sin transacción propia (la del llamador): úsese solo en pruebas o dentro de otra transacción. */
    public RefundService(PaymentRefundPort refunds, PaymentLedgerPort ledger, Clock clock, Supplier<UUID> ids) {
        this(refunds, ledger, Atomic.NONE, clock, ids);
    }

    /**
     * Registra un reembolso en estado {@code REQUESTED}. Idempotente por llave.
     *
     * @throws com.jclinical.payments.domain.review.NotAuthorizedException si el actor no es administrador
     * @throws RefundTransactionNotFoundException si la transacción no está en el ledger
     * @throws IllegalArgumentException si la moneda no es la de la transacción
     * @throws RefundIdempotencyConflictException si la llave existe con otros datos
     * @throws RefundExceedsChargeException si el acumulado excedería el cobro
     */
    public RefundResult register(RefundRequest request, CaseActor actor) {
        actor.requireAdministrator();
        return atomic.run(() -> {
            Optional<PaymentRefund> existing = refunds.findByKey(request.idempotencyKey());
            if (existing.isPresent()) {
                PaymentRefund refund = existing.get();
                if (!refund.transactionId().equals(request.transactionId())
                        || refund.amountCents() != request.amountCents()
                        || !refund.currency().equals(request.currency())) {
                    throw new RefundIdempotencyConflictException(request.idempotencyKey());
                }
                return new RefundResult(refund, false);
            }
            PaymentTransaction charged = refunds.lockTransaction(request.transactionId())
                    .orElseThrow(() -> new RefundTransactionNotFoundException(request.transactionId()));
            if (!charged.currency().equals(request.currency())) {
                throw new IllegalArgumentException("La moneda del reembolso no es la de la transacción");
            }
            long already = refunds.sumActiveRefunds(request.transactionId());
            if (already + request.amountCents() > charged.amountCents()) {
                throw new RefundExceedsChargeException(request.transactionId(), charged.amountCents(), already,
                        request.amountCents());
            }
            PaymentRefund refund = new PaymentRefund(ids.get(), request.idempotencyKey(), request.transactionId(),
                    request.amountCents(), request.currency(), clock.instant(), request.externalReference(),
                    actor.staffId(), RefundStatus.REQUESTED);
            refunds.insert(refund, entry(refund.refundId(), RefundStatus.REQUESTED, actor, "REGISTERED"));
            return new RefundResult(refund, true);
        });
    }

    /**
     * {@code REQUESTED → COMPLETED} con la referencia o comprobante externo.
     *
     * @throws IllegalArgumentException si la referencia está vacía
     * @throws IllegalStateException si el reembolso no está en {@code REQUESTED}
     */
    public void markCompleted(UUID refundId, CaseActor actor, String externalReference) {
        actor.requireAdministrator();
        if (externalReference == null || externalReference.isBlank()) {
            throw new IllegalArgumentException("La referencia o comprobante externo es obligatoria");
        }
        transition(refundId, actor, RefundStatus.COMPLETED, externalReference, "COMPLETED");
    }

    /** {@code REQUESTED → FAILED}: libera el monto para un intento nuevo. */
    public void markFailed(UUID refundId, CaseActor actor, String note) {
        actor.requireAdministrator();
        transition(refundId, actor, RefundStatus.FAILED, null, note == null || note.isBlank() ? "FAILED" : note);
    }

    /** @return lo cobrado frente a lo devuelto acumulado de una transacción. */
    public RefundReconciliation reconcile(String transactionId) {
        PaymentTransaction charged = ledger.find(transactionId)
                .orElseThrow(() -> new RefundTransactionNotFoundException(transactionId));
        return new RefundReconciliation(transactionId, charged.amountCents(), refunds.sumActiveRefunds(transactionId));
    }

    /** @return transacciones con más reembolso que cobro; debe ser vacío (Gate-P). */
    public List<String> findOverRefunded() {
        return refunds.findOverRefundedTransactionIds();
    }

    private void transition(UUID refundId, CaseActor actor, RefundStatus next, String reference, String note) {
        atomic.run(() -> {
            if (!refunds.compareAndSetStatus(refundId, RefundStatus.REQUESTED, next, reference)) {
                throw new IllegalStateException("El reembolso " + refundId + " no existe o ya no está en REQUESTED");
            }
            refunds.appendHistory(entry(refundId, next, actor, note));
            return null;
        });
    }

    private RefundHistoryEntry entry(UUID refundId, RefundStatus status, CaseActor actor, String note) {
        return new RefundHistoryEntry(refundId, status, actor.staffId(), note, clock.instant());
    }
}
