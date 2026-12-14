package com.jclinical.messaging.outbox;

import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Dispara el relay del outbox. Publica en lotes pequenos repetidos: {@code batch-size=1} en bucle mientras
 * haya eventos, con tope de {@value #MAX_PUBLICATIONS_PER_CYCLE} publicaciones por ciclo (R-14, N-12), cada
 * una en su propia transaccion para que un ACK seguido de un rollback solo pueda duplicar un evento. El
 * timeout de confirm (3 s) lo aplica el sender. No aumentar el lote ni desplegar un segundo relay sin medir
 * (Gate 2): el orden entre eventos depende de un unico relay.
 */
@Slf4j
public class OutboxRelayScheduler {

    /** Lote por transaccion (R-14). */
    public static final int DEFAULT_BATCH_SIZE = 1;

    /** Tope duro de publicaciones por ciclo; la configuracion no puede superarlo. */
    public static final int MAX_PUBLICATIONS_PER_CYCLE = 20;

    private final OutboxRelay relay;
    private final TransactionTemplate transactions;
    private final int batchSize;
    private final int maxPerCycle;

    public OutboxRelayScheduler(OutboxRelay relay, TransactionTemplate transactions, int batchSize, int maxPerCycle) {
        this.relay = relay;
        this.transactions = transactions;
        this.batchSize = Math.max(1, batchSize);
        this.maxPerCycle = Math.min(Math.max(1, maxPerCycle), MAX_PUBLICATIONS_PER_CYCLE);
    }

    /**
     * Un ciclo: repite {@code relayBatch(batchSize)} (una transaccion por iteracion) hasta {@code maxPerCycle}
     * publicaciones, hasta que no quede nada que avanzar o hasta el primer fallo. No lanza excepciones del
     * broker: las absorbe el relay (la fila se conserva).
     */
    @Scheduled(
            fixedDelayString = "${app.messaging.outbox.dispatch-delay-ms:500}",
            initialDelayString = "${app.messaging.outbox.initial-delay-ms:2000}")
    public void relayPending() {
        int delivered = 0;
        for (int iteration = 0; iteration < maxPerCycle; iteration++) {
            OutboxRelay.Result result = transactions.execute(status -> relay.relayBatch(batchSize));
            if (result == null) {
                break;
            }
            delivered += result.delivered();
            if (result.stopped() || result.processed() == 0) {
                break;
            }
        }
        if (delivered > 0) {
            log.debug("Outbox: {} eventos entregados al broker.", delivered);
        }
    }
}
