package com.jclinical.payments.domain.issuance;

import com.jclinical.payments.domain.fraud.FraudAssessmentPort.PreQrResponse;
import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import com.jclinical.payments.domain.tx.Atomic;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Doble de prueba en memoria de {@link IssuanceStore} que imita las garantias de la base: comando unico,
 * un solo intent vivo por solicitud, intento unico por solicitud, id y evento origen unicos, CAS por estado
 * y una transaccion que revierte todo si el trabajo lanza ({@link #run}). Cuenta la profundidad de
 * transaccion para comprobar que Agenda y Pey se llaman fuera de ella.
 */
final class InMemoryIssuanceStore implements IssuanceStore, Atomic {

    /** Fila de intent con los campos que B6 escribe. */
    static final class Row {
        IssuanceIntent intent;
        UUID patientId;
        UUID sourceEventId;
        PaymentIntentStatus status;
        String failureReason;
        String chargeId;
        Instant expiresAt;
        String qrPayload;
        byte[] qrImage;
    }

    final Map<UUID, ConsumedCommand> commands = new LinkedHashMap<>();
    final Map<UUID, Row> intents = new LinkedHashMap<>();
    final List<PreQrResponse> reviews = new ArrayList<>();
    /** Cada elemento toma una foto de otro doble (p. ej. los eventos) y devuelve la accion que la restaura. */
    final List<Supplier<Runnable>> snapshotters = new ArrayList<>();
    int depth;
    /** Si no es nulo, el siguiente CAS ISSUING -> ISSUED/CANCELLED pierde la carrera y deja este estado. */
    PaymentIntentStatus stealIssuingTo;

    // ---- Atomic ----
    @Override
    public <T> T run(Supplier<T> work) {
        Map<UUID, ConsumedCommand> savedCommands = new LinkedHashMap<>(commands);
        Map<UUID, Row> savedIntents = new LinkedHashMap<>();
        intents.forEach((id, row) -> savedIntents.put(id, copy(row)));
        int savedReviews = reviews.size();
        List<Runnable> restores = new ArrayList<>();
        snapshotters.forEach(s -> restores.add(s.get()));
        depth++;
        try {
            return work.get();
        } catch (RuntimeException failure) {
            commands.clear();
            commands.putAll(savedCommands);
            intents.clear();
            intents.putAll(savedIntents);
            while (reviews.size() > savedReviews) {
                reviews.remove(reviews.size() - 1);
            }
            restores.forEach(Runnable::run);
            throw failure;
        } finally {
            depth--;
        }
    }

    private static Row copy(Row row) {
        Row c = new Row();
        c.intent = row.intent;
        c.patientId = row.patientId;
        c.sourceEventId = row.sourceEventId;
        c.status = row.status;
        c.failureReason = row.failureReason;
        c.chargeId = row.chargeId;
        c.expiresAt = row.expiresAt;
        c.qrPayload = row.qrPayload;
        return c;
    }

    // ---- IssuanceStore ----
    @Override
    public boolean claimCommand(UUID commandId, UUID requestId) {
        if (commands.containsKey(commandId)) {
            return false;
        }
        commands.put(commandId, new ConsumedCommand(commandId, IssuanceOutcomes.PROCESSING, requestId, null));
        return true;
    }

    @Override
    public Optional<ConsumedCommand> findCommand(UUID commandId) {
        return Optional.ofNullable(commands.get(commandId));
    }

    @Override
    public void resolveCommand(UUID commandId, String outcome, String reason) {
        ConsumedCommand current = commands.get(commandId);
        commands.put(commandId, new ConsumedCommand(commandId, outcome, current.requestId(), reason));
    }

    @Override
    public CreateOutcome createIntent(IssuanceIntent intent, UUID patientId, UUID sourceEventId) {
        for (Row row : intents.values()) {
            if (row.intent.requestId().equals(intent.requestId()) && row.status.isLive()) {
                return CreateOutcome.LIVE_INTENT_EXISTS;
            }
        }
        for (Row row : intents.values()) {
            if (row.intent.requestId().equals(intent.requestId()) && row.intent.attemptNumber() == intent.attemptNumber()) {
                return CreateOutcome.ATTEMPT_EXISTS;
            }
        }
        if (intents.containsKey(intent.id())) {
            return CreateOutcome.INTENT_ID_IN_USE;
        }
        for (Row row : intents.values()) {
            if (sourceEventId.equals(row.sourceEventId)) {
                return CreateOutcome.SOURCE_EVENT_EXISTS;
            }
        }
        Row row = new Row();
        row.intent = intent;
        row.patientId = patientId;
        row.sourceEventId = sourceEventId;
        row.status = PaymentIntentStatus.ASSESSING;
        intents.put(intent.id(), row);
        return CreateOutcome.CREATED;
    }

    @Override
    public Optional<IssuanceIntent> findBySourceEvent(UUID sourceEventId) {
        return intents.values().stream().filter(r -> sourceEventId.equals(r.sourceEventId)).findFirst()
                .map(r -> r.intent.withStatus(r.status));
    }

    @Override
    public boolean casStatus(UUID intentId, PaymentIntentStatus expected, PaymentIntentStatus next, String failureReason) {
        Row row = intents.get(intentId);
        if (row == null || row.status != expected) {
            return false;
        }
        row.status = next;
        if (failureReason != null) {
            row.failureReason = failureReason;
        }
        return true;
    }

    @Override
    public boolean markIssued(UUID intentId, String chargeId, Instant expiresAt, String qrPayload, byte[] qrImagePng) {
        boolean moved = chargeAndMove(intentId, PaymentIntentStatus.ISSUED, chargeId, expiresAt, qrPayload, null);
        if (moved) {
            intents.get(intentId).qrImage = qrImagePng;
        }
        return moved;
    }

    @Override
    public boolean markCancelledWithCharge(UUID intentId, String chargeId, Instant expiresAt, String qrPayload,
                                           String reason) {
        return chargeAndMove(intentId, PaymentIntentStatus.CANCELLED, chargeId, expiresAt, qrPayload, reason);
    }

    private boolean chargeAndMove(UUID intentId, PaymentIntentStatus next, String chargeId, Instant expiresAt,
                                  String qrPayload, String reason) {
        Row row = intents.get(intentId);
        if (row != null && stealIssuingTo != null) {
            row.status = stealIssuingTo;
            stealIssuingTo = null;
        }
        if (row == null || row.status != PaymentIntentStatus.ISSUING) {
            return false;
        }
        row.status = next;
        row.chargeId = chargeId;
        row.expiresAt = expiresAt;
        row.qrPayload = qrPayload;
        row.failureReason = reason;
        return true;
    }

    @Override
    public boolean attachChargeToUnknown(UUID intentId, String chargeId, Instant expiresAt, String qrPayload) {
        Row row = intents.get(intentId);
        if (row == null || row.status != PaymentIntentStatus.UNKNOWN) {
            return false;
        }
        row.chargeId = chargeId;
        row.expiresAt = expiresAt;
        row.qrPayload = qrPayload;
        return true;
    }

    @Override
    public void recordPreQrReview(UUID intentId, UUID clinicId, UUID requestId, PreQrResponse response) {
        reviews.add(response);
    }

    PaymentIntentStatus statusOf(UUID intentId) {
        Row row = intents.get(intentId);
        return row == null ? null : row.status;
    }

    Row row(UUID intentId) {
        return intents.get(intentId);
    }
}
