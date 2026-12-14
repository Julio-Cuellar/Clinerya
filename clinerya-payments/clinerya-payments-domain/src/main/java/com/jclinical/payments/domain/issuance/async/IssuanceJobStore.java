package com.jclinical.payments.domain.issuance.async;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistencia de {@code payments.payment_issuance_jobs}. Todo metodo es compare-and-set (verifica filas afectadas) y
 * <b>nunca</b> sostiene un bloqueo de fila mas alla de la transaccion de quien llama; ninguno llama a Pey ni a otro
 * modulo. Los metodos que deben ir en la misma transaccion que un cambio de estado del intent lo indican; el
 * llamador usa {@code Atomic} para unirlos.
 */
public interface IssuanceJobStore {

    /**
     * Inserta el trabajo {@link IssuanceJobState#READY} reservando cupo <b>de forma atomica</b> (p. ej. bloqueo
     * consultivo transaccional + conteo de trabajos vivos), dentro de la transaccion de aceptacion.
     *
     * @param globalQueueCap maximo de trabajos vivos en total
     * @param clinicQueueCap maximo de trabajos vivos por clinica
     */
    InsertJobResult insertIfCapacity(IssuanceJob job, int globalQueueCap, int clinicQueueCap);

    /** @return el snapshot del trabajo (lectura simple, sin bloqueo) */
    Optional<IssuanceJob> find(UUID intentId);

    /** @return estado actual del trabajo */
    Optional<IssuanceJobState> stateOf(UUID intentId);

    /**
     * Reclama el siguiente trabajo {@code READY} con {@code available_at <= now} ({@code FOR UPDATE SKIP LOCKED}),
     * lo pasa a {@code LEASED}, incrementa {@code lease_generation} y fija owner y {@code lease_until = now + lease}.
     * Respeta los topes de trabajos en vuelo ({@code LEASED + CALL_STARTED}) global y por clinica: si no hay cupo o
     * no hay trabajo, devuelve vacio. Una clinica con backlog no debe monopolizar: elegir por antiguedad entre
     * clinicas con cupo libre.
     */
    Optional<LeasedJob> claimNext(String owner, Instant now, Duration lease, int maxInFlightGlobal,
                                  int maxInFlightPerClinic);

    /** Renueva el lease si el token (owner + generacion) sigue vigente y el estado es {@code LEASED}. */
    boolean heartbeat(UUID intentId, String owner, long generation, Instant newLeaseUntil);

    /**
     * Barrera irreversible: {@code LEASED → CALL_STARTED} con {@code call_started_at}, solo si el token es el
     * vigente y el lease no vencio. <b>Debe ejecutarse en la misma transaccion</b> que el CAS del intent
     * {@code ASSESSING → ISSUING}; si cualquiera falla, ambos revierten.
     */
    boolean markCallStarted(UUID intentId, String owner, long generation, Instant callStartedAt, Instant now);

    /** Fija la cota de hold confirmada por Agenda y la caducidad conservadora del QR (antes de la barrera). */
    boolean recordBounds(UUID intentId, String owner, long generation, Instant renewedHoldExpiresAt,
                         Instant qrExpiresAt);

    /** {@code LEASED → READY} (fallo local demostrablemente anterior a cualquier POST) con nuevo {@code available_at}. */
    boolean releaseToReady(UUID intentId, String owner, long generation, Instant availableAt, String safeErrorCode);

    /** Cierra el trabajo: {@code → DONE} desde {@code LEASED} o {@code CALL_STARTED} con el token vigente. */
    boolean complete(UUID intentId, String owner, long generation);

    /** {@code → NEEDS_REVIEW} (cualquier estado vivo) con un codigo seguro; idempotente. */
    boolean markNeedsReview(UUID intentId, String safeErrorCode);

    /**
     * Cierre CAS de B12: {@code CALL_STARTED → NEEDS_REVIEW} (o {@code LEASED} con lease vencido/ausente). No debe
     * actuar sobre un lease vigente.
     */
    boolean closeOrphan(UUID intentId, Instant now);

    /**
     * {@code LEASED} con lease vencido y <b>sin</b> barrera → {@code READY} con generacion + 1.
     *
     * @return numero de trabajos recuperados
     */
    int recoverExpiredLeases(Instant now);

    /** Trabajos {@code READY} cuyo {@code acceptance_deadline} ya paso: para cerrarlos de forma segura. */
    java.util.List<UUID> findExpiredBeforeStart(Instant now, int limit);

    /** Cierra con CAS {@code READY → DONE} solo si el acceptance deadline ya paso. */
    default boolean closeExpiredBeforeStart(UUID intentId, Instant now) {
        throw new UnsupportedOperationException("H3: lo implementa JdbcIssuanceJobStore");
    }

    /** Metricas de cola sin PII. */
    JobQueueStats stats(Instant now);

    /**
     * @param ready trabajos {@code READY}; @param inFlight {@code LEASED + CALL_STARTED}; @param oldestReadyAge edad del
     *        mas antiguo {@code READY} (cero si no hay)
     */
    record JobQueueStats(int ready, int inFlight, Duration oldestReadyAge) {}
}
