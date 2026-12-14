package com.jclinical.payments.domain.digital;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Persistencia de acciones del personal (la implementa el frente A con JDBC; el servicio de B la usa dentro de {@code Atomic}). */
public interface PaymentStaffActionStore {

    /** Accion previa con esa llave de idempotencia en la clinica (para responder igual a un reintento). */
    Optional<PaymentStaffAction> findByIdempotencyKey(UUID clinicId, String idempotencyKey);

    Optional<PaymentStaffAction> findById(UUID clinicId, UUID actionId);

    /**
     * Inserta una accion {@code REQUESTED}. Si la llave ya existe en la clinica devuelve la existente
     * ({@link InsertResult#created()} = false) sin escribir nada; si viola el indice de "una reemision en curso por intent"
     * lanza {@link ActionInProgressException}.
     */
    InsertResult insertRequested(PaymentStaffAction action);

    /** Cuantas acciones de ese tipo se pidieron para el intent desde {@code since} (limite por hora y por intent). */
    int countByIntentSince(UUID clinicId, UUID intentId, PaymentStaffAction.Kind kind, Instant since);

    /** Cuantas acciones de ese tipo se pidieron en la clinica desde {@code since} (limite por clinica). */
    int countByClinicSince(UUID clinicId, PaymentStaffAction.Kind kind, Instant since);

    /** Ultima solicitud de ese tipo para el intent (separacion minima entre reenvios). */
    Optional<Instant> lastRequestedAt(UUID clinicId, UUID intentId, PaymentStaffAction.Kind kind);

    /**
     * Cierra una accion que esta en {@code REQUESTED}. Idempotente: devuelve {@code false} (sin error) si ya estaba en un
     * estado final o si {@code actionId} no pertenece a {@code clinicId}.
     */
    boolean markProcessed(UUID clinicId, UUID actionId, PaymentStaffAction.Status status, String outcomeCode, Instant at);

    record InsertResult(PaymentStaffAction action, boolean created) {}

    /** Ya hay una reemision en curso para el intent (indice parcial unico). */
    class ActionInProgressException extends RuntimeException {
        public ActionInProgressException(String message) { super(message); }
    }
}
