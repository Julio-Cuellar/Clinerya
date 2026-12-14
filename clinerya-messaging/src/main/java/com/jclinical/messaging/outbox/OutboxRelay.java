package com.jclinical.messaging.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.messaging.alerts.LoggingMessagingAlerts;
import com.jclinical.messaging.alerts.MessagingAlerts;
import lombok.extern.slf4j.Slf4j;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.UUID;

/**
 * Entrega al broker los eventos pendientes del outbox, en el orden en que se publicaron.
 *
 * <p>Un evento solo se marca publicado (la fila se borra) cuando {@link OutboxEventSender#send} vuelve sin
 * excepcion, es decir, tras el confirm correlacionado del broker y sin retorno de mensaje no enrutable
 * (I5, E14). Ante un fallo el relay conserva la fila:
 * <ul>
 *   <li><b>Fallo atribuible al evento</b> (nack, return, timeout, error de envio): se cuenta el intento
 *       ({@code markFailed}) y el relay se detiene en este ciclo para no alterar el orden de los demas
 *       (una cancelacion no debe llegar antes que el agendado de la misma cita). Al llegar a
 *       {@code maxAttempts} fallos el evento se aparta como {@code dead}, se alerta y el relay
 *       <b>continua</b> con la fila siguiente, para que un solo evento no bloquee el outbox de toda la
 *       aplicacion.</li>
 *   <li><b>Indisponibilidad global del broker</b> ({@link OutboxBrokerUnavailableException}): el relay se
 *       detiene sin contar el intento; una caida del broker no aparta eventos sanos.</li>
 *   <li><b>Evento irreconstruible</b> (su clase ya no existe o el JSON no corresponde): se aparta de
 *       inmediato como {@code dead} y el relay sigue.</li>
 * </ul>
 *
 * <p>Los logs y el {@code last_error} guardado nunca incluyen el payload ni mensajes de excepcion de
 * deserializacion (Jackson cita los valores invalidos): solo ids, clave de ruteo y nombres de clase.
 *
 * <p>La entrega es al-menos-una-vez: si el broker acepta el mensaje pero la transaccion que lo
 * marca como publicado no confirma, o si el confirm expira aunque el broker lo haya aceptado, se volvera a
 * enviar. Los consumidores deben ser idempotentes (I6). Sin supuesto de orden entre eventos distintos.
 */
@Slf4j
public class OutboxRelay {

    /** Fallos correlacionados del mismo evento antes de apartarlo como {@code dead} (E14). */
    public static final int DEFAULT_MAX_ATTEMPTS = 5;
    private static final long INITIAL_CRITICAL_BACKOFF_SECONDS = 2;
    private static final long MAX_CRITICAL_BACKOFF_SECONDS = 300;
    private static final Set<String> CRITICAL_EXACT_KEYS = Set.of(
            "appointment.request.resolved", "payment.retry.requested");

    private final OutboxStore store;
    private final OutboxEventSender sender;
    private final ObjectMapper objectMapper;
    private final MessagingAlerts alerts;
    private final int maxAttempts;
    private final Clock clock;

    public OutboxRelay(OutboxStore store, OutboxEventSender sender, ObjectMapper objectMapper) {
        this(store, sender, objectMapper, new LoggingMessagingAlerts(), DEFAULT_MAX_ATTEMPTS);
    }

    public OutboxRelay(OutboxStore store, OutboxEventSender sender, ObjectMapper objectMapper,
                       MessagingAlerts alerts, int maxAttempts) {
        this(store, sender, objectMapper, alerts, maxAttempts, Clock.systemUTC());
    }

    public OutboxRelay(OutboxStore store, OutboxEventSender sender, ObjectMapper objectMapper,
                       MessagingAlerts alerts, int maxAttempts, Clock clock) {
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts debe ser >= 1");
        }
        this.store = store;
        this.sender = sender;
        this.objectMapper = objectMapper;
        this.alerts = alerts;
        this.maxAttempts = maxAttempts;
        this.clock = clock;
    }

    /**
     * Resultado de un ciclo.
     *
     * @param delivered eventos confirmados por el broker y marcados como publicados.
     * @param dead      eventos apartados como {@code dead} en este ciclo.
     * @param stopped   {@code true} si el ciclo se corto por un fallo (el siguiente ciclo reintenta).
     */
    public record Result(int delivered, int dead, boolean stopped) {

        /** Eventos que avanzaron (entregados o apartados): si es 0 no hay nada mas que hacer ahora. */
        public int processed() {
            return delivered + dead;
        }
    }

    /**
     * @return cuantos eventos se entregaron en este ciclo.
     * @see #relayBatch(int)
     */
    public int relay(int batchSize) {
        return relayBatch(batchSize).delivered();
    }

    /**
     * Reclama hasta {@code batchSize} eventos pendientes en orden y los entrega. Debe ejecutarse dentro de
     * una transaccion (el store bloquea las filas con SKIP LOCKED). Efectos: borra la fila de cada evento
     * confirmado; incrementa {@code attempts}/{@code last_error} o aparta como {@code dead} los fallidos.
     */
    public Result relayBatch(int batchSize) {
        int delivered = 0;
        int dead = 0;
        for (OutboxEvent event : store.claimBatch(batchSize)) {
            Object payload;
            try {
                payload = objectMapper.readValue(event.payload(), Class.forName(event.payloadType()));
            } catch (ClassNotFoundException | java.io.IOException exception) {
                String reason = "No se puede reconstruir como " + event.payloadType() + ": "
                        + exception.getClass().getSimpleName();
                log.error("Evento {} ({}) apartado: {}", event.id(), event.routingKey(), reason);
                setAsideAsDead(event, event.attempts(), reason);
                dead++;
                continue;
            }
            try {
                sender.send(event.id(), event.routingKey(), payload);
            } catch (OutboxBrokerUnavailableException exception) {
                log.warn("Broker no disponible al entregar el evento {} ({}): {}; se reintenta en el siguiente ciclo.",
                        event.id(), event.routingKey(), exception.getMessage());
                return new Result(delivered, dead, true);
            } catch (RuntimeException exception) {
                String reason = reasonOf(exception);
                int attempts = event.attempts() + 1;
                boolean critical = isCritical(event.routingKey());
                long backoffSeconds = critical ? criticalBackoffSeconds(attempts) : 0;
                if (critical) {
                    LocalDateTime retryAt = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC)
                            .plusSeconds(backoffSeconds);
                    store.markFailed(event.id(), reason, retryAt);
                    if (attempts == maxAttempts - 1) {
                        alerts.outboxCriticalRetry(event.id(), event.routingKey(), attempts, maxAttempts,
                                backoffSeconds);
                    }
                } else {
                    store.markFailed(event.id(), reason);
                }
                if (attempts >= maxAttempts) {
                    log.error("Evento {} ({}) agoto {} intentos: {}", event.id(), event.routingKey(), attempts, reason);
                    setAsideAsDead(event, attempts, reason);
                    dead++;
                    continue;
                }
                log.warn("El broker no confirmo el evento {} ({}) (intento {} de {}): {}; reintento con backoff de {} segundos.",
                        event.id(), event.routingKey(), attempts, maxAttempts, reason, backoffSeconds);
                return new Result(delivered, dead, true);
            }
            store.markPublished(event.id());
            delivered++;
        }
        return new Result(delivered, dead, false);
    }

    /** Restaura un evento dead a pending con backoff inicial; registra solo su id. */
    public int replayDead(UUID eventId) {
        LocalDateTime retryAt = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC)
                .plusSeconds(INITIAL_CRITICAL_BACKOFF_SECONDS);
        boolean replayed = store.replayDead(eventId, retryAt);
        if (replayed) {
            log.info("Outbox replay solicitado para evento {}", eventId);
            return 1;
        }
        return 0;
    }

    /** Restaura hasta {@code limit} eventos dead con backoff inicial. */
    public int replayDeadBatch(int limit) {
        if (limit < 1) {
            return 0;
        }
        LocalDateTime retryAt = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC)
                .plusSeconds(INITIAL_CRITICAL_BACKOFF_SECONDS);
        int replayed = store.replayDeadBatch(limit, retryAt);
        if (replayed > 0) {
            log.info("Outbox replay por lote restauró {} eventos dead", replayed);
        }
        return replayed;
    }

    private static boolean isCritical(String routingKey) {
        return CRITICAL_EXACT_KEYS.contains(routingKey) || routingKey.startsWith("payment.codi.");
    }

    private static long criticalBackoffSeconds(int attempts) {
        int exponent = Math.max(1, Math.min(attempts, 8));
        return Math.min(MAX_CRITICAL_BACKOFF_SECONDS, INITIAL_CRITICAL_BACKOFF_SECONDS * (1L << (exponent - 1)));
    }

    private void setAsideAsDead(OutboxEvent event, int attempts, String reason) {
        store.markDead(event.id(), reason);
        alerts.outboxEventDead(event.id(), event.routingKey(), attempts, reason);
    }

    /** Motivo saneado: el mensaje de nuestras excepciones de entrega, o solo la clase de cualquier otra. */
    private static String reasonOf(RuntimeException exception) {
        return exception instanceof OutboxDeliveryException
                ? exception.getMessage()
                : exception.getClass().getName();
    }
}
