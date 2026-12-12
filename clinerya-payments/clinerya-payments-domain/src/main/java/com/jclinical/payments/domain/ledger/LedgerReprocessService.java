package com.jclinical.payments.domain.ledger;

import com.jclinical.payments.domain.conflict.ConflictResult;
import com.jclinical.payments.domain.conflict.HardConflictService;
import com.jclinical.payments.domain.conflict.PaymentObservation;

import java.util.ArrayList;
import java.util.List;

/**
 * Reproceso de la bandeja M3 hacia el ledger (M-casos): toda transacción recibida antes de B14,
 * incluidas las secundarias de Gate 1, pasa por {@link HardConflictService}, de modo que se
 * clasifica igual que en línea y abre sus casos. Es idempotente: se puede correr varias veces.
 *
 * <p>Las filas {@code DUPLICATE} de la bandeja son re-notificaciones de una transacción ya guardada
 * (mismo {@code transaction_id}) y se ignoran (F-09); un {@code transaction_id} distinto llega como
 * fila propia y sí abre caso {@code DUPLICATE}. Una fila sin intent, monto, moneda o {@code paidAt}
 * se cuenta y se omite.
 */
public class LedgerReprocessService {

    private final InboxTransactionSource source;
    private final HardConflictService conflicts;

    public LedgerReprocessService(InboxTransactionSource source, HardConflictService conflicts) {
        this.source = source;
        this.conflicts = conflicts;
    }

    /**
     * Procesa una pasada de hasta {@code maxRows} filas pendientes.
     *
     * @return el resumen; {@code failed} cuenta las filas cuyos datos contradicen el ledger o el
     *         intent (la pasada continúa con las demás)
     */
    public ReprocessReport reprocess(int maxRows) {
        int recorded = 0;
        int already = 0;
        int ignored = 0;
        int incomplete = 0;
        int noIntent = 0;
        List<String> failed = new ArrayList<>();
        for (InboxTransaction row : source.pending(maxRows)) {
            if (row.isRenotification()) {
                ignored++;
                continue;
            }
            if (row.intentId() == null) {
                noIntent++;
                continue;
            }
            if (row.amountCents() == null || row.currency() == null || row.paidAt() == null
                    || row.chargeId() == null || row.transactionId() == null) {
                incomplete++;
                continue;
            }
            try {
                ConflictResult result = conflicts.record(new PaymentObservation(row.intentId(), row.transactionId(),
                        row.chargeId(), row.amountCents(), row.currency(), row.paidAt(),
                        LedgerSource.REPROCESS_INBOX));
                if (result.outcome() == ConflictResult.Outcome.RECORDED) {
                    recorded++;
                } else {
                    already++;
                }
            } catch (RuntimeException ex) {
                failed.add(row.transactionId());
            }
        }
        return new ReprocessReport(recorded, already, ignored, incomplete, noIntent, failed.size(), List.copyOf(failed));
    }
}
