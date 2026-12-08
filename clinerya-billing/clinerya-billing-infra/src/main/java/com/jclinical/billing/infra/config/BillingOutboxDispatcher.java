package com.jclinical.billing.infra.config;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.billing.domain.ports.out.TransactionRunnerPort;
import com.jclinical.billing.infra.adapters.out.persistence.BillingOutboxRow;
import com.jclinical.billing.infra.adapters.out.persistence.BillingOutboxStore;
import com.jclinical.core.events.DomainEventPublisherPort;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Publica a RabbitMQ los eventos de la bandeja de salida de Billing, en el orden en que se guardaron.
 * La entrega es al menos una vez: los consumidores deben ser idempotentes por {@code sourceEventId}.
 * Si el broker falla se reintenta con espera creciente (hasta 15 minutos) y se corta el lote para no
 * adelantar eventos; un evento ilegible se aparta como muerto para no frenar a los demás.
 */
public class BillingOutboxDispatcher {

    private static final Logger log = LoggerFactory.getLogger(BillingOutboxDispatcher.class);
    private static final Duration BASE_DELAY = Duration.ofSeconds(5);
    private static final Duration MAX_DELAY = Duration.ofMinutes(15);
    private static final Duration RETENTION = Duration.ofDays(7);

    private final BillingOutboxStore store;
    private final DomainEventPublisherPort publisher;
    private final ObjectMapper json;
    private final TransactionRunnerPort transactions;
    private final Clock clock;
    private final int batchSize;

    public BillingOutboxDispatcher(BillingOutboxStore store, DomainEventPublisherPort publisher, ObjectMapper json,
                                   TransactionRunnerPort transactions, Clock clock, int batchSize) {
        this.store = store;
        this.publisher = publisher;
        this.json = json;
        this.transactions = transactions;
        this.clock = clock;
        this.batchSize = batchSize;
    }

    @Scheduled(fixedDelayString = "${app.billing.outbox.dispatch-delay-ms:2000}",
            initialDelayString = "${app.billing.outbox.initial-delay-ms:5000}")
    /**
     * Publica un lote de eventos pendientes de la bandeja. Un fallo no se pierde: el evento se reintenta con
     * espera creciente, y un error del lote completo solo se registra para el siguiente ciclo.
     */
    public void run() {
        try {
            int published = transactions.inTransaction(this::dispatchBatch);
            if (published > 0) {
                log.info(">>>> [BILLING] Outbox: {} evento(s) publicados", published);
            }
        } catch (RuntimeException e) {
            log.error(">>>> [BILLING] Error al despachar la bandeja de salida", e);
        }
    }

    @Scheduled(cron = "${app.billing.outbox.purge-cron:0 30 3 * * *}")
    /** Borra los eventos ya publicados que superaron el periodo de retención. */
    public void purge() {
        try {
            int removed = store.purgePublishedBefore(clock.instant().minus(RETENTION));
            if (removed > 0) {
                log.info(">>>> [BILLING] Outbox: {} evento(s) publicados antiguos eliminados", removed);
            }
        } catch (RuntimeException e) {
            log.error(">>>> [BILLING] Error al depurar la bandeja de salida", e);
        }
    }

    /** @return cuántos eventos se publicaron en este lote */
    public int dispatchBatch() {
        Instant now = clock.instant();
        List<BillingOutboxRow> rows = store.claimDue(batchSize, now);
        int published = 0;
        for (BillingOutboxRow row : rows) {
            Map<?, ?> payload;
            try {
                payload = json.readValue(row.payload(), Map.class);
            } catch (JsonProcessingException e) {
                log.error(">>>> [BILLING] Evento ilegible en la bandeja, se aparta: id={} key={}", row.id(), row.routingKey());
                store.markDead(row.id(), "Payload ilegible: " + e.getOriginalMessage());
                continue;
            }
            try {
                publisher.publish(row.routingKey(), payload);
            } catch (RuntimeException e) {
                store.markFailed(row.id(), String.valueOf(e.getMessage()), now.plus(backoff(row.attempts())));
                log.warn(">>>> [BILLING] No se pudo publicar el evento {} ({}), se reintenta", row.id(), row.routingKey());
                break;
            }
            store.markPublished(row.id(), now);
            published++;
        }
        return published;
    }

    private static Duration backoff(int attempts) {
        long factor = 1L << Math.min(attempts, 20);
        Duration delay = BASE_DELAY.multipliedBy(factor);
        return delay.compareTo(MAX_DELAY) > 0 ? MAX_DELAY : delay;
    }
}
