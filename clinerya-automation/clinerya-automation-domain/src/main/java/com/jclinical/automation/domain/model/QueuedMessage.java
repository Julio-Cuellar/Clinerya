package com.jclinical.automation.domain.model;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.time.Instant;

/**
 * Mensaje en la cola de salida. {@code templateParameters} son los valores que llenan la plantilla
 * aprobada cuando la ventana de 24 h de WhatsApp esta cerrada. {@code templateName}: plantilla propia del
 * mensaje (el recordatorio de cita, con sus botones); null usa la general de la clinica.
 */
public record QueuedMessage(
        UUID id,
        UUID clinicId,
        String phone,
        Audience audience,
        OutboundReply reply,
        List<String> templateParameters,
        int attempts,
        LocalDateTime createdAt,
        String templateName,
        UUID paymentIntentId,
        Integer paymentAttempt,
        Instant expiresAt,
        boolean queuedProgress,
        String paymentMessageKind
) {

    public enum Audience {
        PATIENT,
        DOCTOR
    }

    public QueuedMessage {
        templateParameters = templateParameters == null ? List.of() : List.copyOf(templateParameters);
    }

    public QueuedMessage(UUID id, UUID clinicId, String phone, Audience audience, OutboundReply reply,
                         List<String> templateParameters, int attempts, LocalDateTime createdAt) {
        this(id, clinicId, phone, audience, reply, templateParameters, attempts, createdAt, null, null, null, null, false, null);
    }

    public QueuedMessage(UUID id, UUID clinicId, String phone, Audience audience, OutboundReply reply,
                         List<String> templateParameters, int attempts, LocalDateTime createdAt, String templateName) {
        this(id, clinicId, phone, audience, reply, templateParameters, attempts, createdAt, templateName, null, null, null, false, null);
    }

    public QueuedMessage(UUID id, UUID clinicId, String phone, Audience audience, OutboundReply reply,
                         List<String> templateParameters, int attempts, LocalDateTime createdAt, String templateName,
                         UUID paymentIntentId, Integer paymentAttempt, Instant expiresAt, boolean queuedProgress) {
        this(id, clinicId, phone, audience, reply, templateParameters, attempts, createdAt, templateName,
                paymentIntentId, paymentAttempt, expiresAt, queuedProgress, null);
    }
}
