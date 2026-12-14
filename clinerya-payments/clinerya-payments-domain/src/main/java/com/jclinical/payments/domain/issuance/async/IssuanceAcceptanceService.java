package com.jclinical.payments.domain.issuance.async;

import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.core.events.PaymentCodiFailedEvent;
import com.jclinical.core.events.PaymentCodiQueuedEvent;
import com.jclinical.core.events.PaymentRetryRejectedEvent;
import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import com.jclinical.payments.domain.issuance.*;
import com.jclinical.payments.domain.tx.Atomic;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Acepta comandos de emision en una transaccion corta y durable; nunca contacta Agenda ni Pey. */
public final class IssuanceAcceptanceService implements IssuanceAcceptancePort {
    private static final String QUEUED = "queued";
    private static final String FAILED = "failed";
    private static final String RETRY_REJECTED = "retry.rejected";

    private final IssuanceStore issuance;
    private final PayerContactPort contacts;
    private final PatientPseudonymizer pseudonymizer;
    private final DomainEventPublisherPort events;
    private final IssuanceJobStore jobs;
    private final Atomic atomic;
    private final IssuanceSettings issuanceSettings;
    private final AsyncIssuanceSettings asyncSettings;
    private final IssuanceMetricsPort metrics;
    private final Clock clock;

    public IssuanceAcceptanceService(IssuanceStore issuance, PayerContactPort contacts,
                                    PatientPseudonymizer pseudonymizer, DomainEventPublisherPort events,
                                    IssuanceJobStore jobs, Atomic atomic, IssuanceSettings issuanceSettings,
                                    AsyncIssuanceSettings asyncSettings, Clock clock) {
        this(issuance, contacts, pseudonymizer, events, jobs, atomic, issuanceSettings, asyncSettings,
                IssuanceMetricsPort.NOOP, clock);
    }

    public IssuanceAcceptanceService(IssuanceStore issuance, PayerContactPort contacts,
                                    PatientPseudonymizer pseudonymizer, DomainEventPublisherPort events,
                                    IssuanceJobStore jobs, Atomic atomic, IssuanceSettings issuanceSettings,
                                    AsyncIssuanceSettings asyncSettings, IssuanceMetricsPort metrics, Clock clock) {
        this.issuance = Objects.requireNonNull(issuance, "issuance");
        this.contacts = Objects.requireNonNull(contacts, "contacts");
        this.pseudonymizer = Objects.requireNonNull(pseudonymizer, "pseudonymizer");
        this.events = Objects.requireNonNull(events, "events");
        this.jobs = Objects.requireNonNull(jobs, "jobs");
        this.atomic = Objects.requireNonNull(atomic, "atomic");
        this.issuanceSettings = Objects.requireNonNull(issuanceSettings, "issuanceSettings");
        this.asyncSettings = Objects.requireNonNull(asyncSettings, "asyncSettings");
        this.metrics = Objects.requireNonNull(metrics, "metrics");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public IssuanceReport accept(IssuanceCommand command) {
        Objects.requireNonNull(command, "command");
        try {
            IssuanceReport report = atomic.run(() -> acceptInTransaction(command));
            if (IssuanceOutcomes.CREATED.equals(report.outcome())) metrics.accepted();
            return report;
        } catch (IssuanceCapacityExceededException full) {
            metrics.capacityRejected(full.reason() == InsertJobResult.GLOBAL_CAPACITY_FULL ? "GLOBAL" : "CLINIC");
            throw full;
        }
    }

    private IssuanceReport acceptInTransaction(IssuanceCommand command) {
        if (!issuance.claimCommand(command.commandId(), command.requestId())) {
            return replay(command);
        }
        if (clock.instant().isAfter(command.validUntil())) {
            String reason = PaymentCodiFailedEvent.REQUEST_EXPIRED;
            issuance.resolveCommand(command.commandId(), IssuanceOutcomes.REJECTED_EXPIRED, reason);
            publishRejected(command, IssuanceOutcomes.REJECTED_EXPIRED, reason);
            return new IssuanceReport(IssuanceOutcomes.REJECTED_EXPIRED, false, null);
        }

        PayerContact payer = contacts.find(command.clinicId(), command.requestId()).orElseThrow(
                () -> new IllegalStateException("La solicitud de pago no existe o no tiene paciente"));
        String patientHmac = pseudonymizer.pseudonym(command.clinicId(), payer.patientId());
        Instant now = clock.instant();
        Instant acceptanceDeadline = command.validUntil().minus(asyncSettings.startMargin());
        IssuanceIntent intent = new IssuanceIntent(command.intentId(), command.clinicId(), command.doctorStaffId(),
                command.requestId(), command.holdId(), command.attemptNumber(), command.depositCents(),
                issuanceSettings.channel(), issuanceSettings.maxReissues(), patientHmac,
                pseudonymizer.keyId(), PaymentIntentStatus.QUEUED);
        CreateOutcome created = issuance.createIntent(intent, payer.patientId(), command.commandId());
        if (created != CreateOutcome.CREATED) {
            String outcome = rejectionOutcome(created);
            String reason = rejectionReason(created);
            issuance.resolveCommand(command.commandId(), outcome, reason);
            publishRejected(command, outcome, reason);
            return new IssuanceReport(outcome, false, null);
        }

        IssuanceJob job = new IssuanceJob(command.intentId(), command.kind(), command.commandId(), command.clinicId(),
                command.requestId(), command.holdId(), command.doctorStaffId(), command.attemptNumber(),
                command.depositCents(), command.validUntil(), acceptanceDeadline, issuanceSettings.channel().name(),
                issuanceSettings.maxReissues(), patientHmac, pseudonymizer.keyId(), now);
        InsertJobResult inserted = jobs.insertIfCapacity(job, asyncSettings.queueCapGlobal(),
                asyncSettings.queueCapPerClinic());
        if (inserted == InsertJobResult.GLOBAL_CAPACITY_FULL || inserted == InsertJobResult.CLINIC_CAPACITY_FULL) {
            throw new IssuanceCapacityExceededException(inserted);
        }
        issuance.resolveCommand(command.commandId(), IssuanceOutcomes.CREATED, null);
        events.publish(DomainEventRoutingKeys.PAYMENT_CODI_QUEUED, new PaymentCodiQueuedEvent(
                PaymentEventIds.queuedEventId(command.intentId()), command.clinicId(), command.requestId(),
                command.intentId(), command.attemptNumber(), acceptanceDeadline, now));
        return new IssuanceReport(IssuanceOutcomes.CREATED, inserted == InsertJobResult.ALREADY_EXISTS,
                PaymentIntentStatus.QUEUED);
    }

    private IssuanceReport replay(IssuanceCommand command) {
        ConsumedCommand consumed = issuance.findCommand(command.commandId()).orElseThrow(
                () -> new IllegalStateException("El comando reclamado no es visible; se reintentara"));
        if (IssuanceOutcomes.CREATED.equals(consumed.outcome())) {
            Optional<IssuanceIntent> existing = issuance.findBySourceEvent(command.commandId());
            return new IssuanceReport(consumed.outcome(), true, existing.map(IssuanceIntent::status).orElse(null));
        }
        publishRejected(command, consumed.outcome(), consumed.reason());
        return new IssuanceReport(consumed.outcome(), true, null);
    }

    private void publishRejected(IssuanceCommand command, String outcome, String reason) {
        Instant now = clock.instant();
        if (command.kind() == IssuanceKind.RETRY_REQUESTED) {
            events.publish(DomainEventRoutingKeys.PAYMENT_RETRY_REJECTED, new PaymentRetryRejectedEvent(
                    PaymentEventIds.eventId(command.commandId(), RETRY_REJECTED), command.clinicId(),
                    command.requestId(), command.intentId(), command.attemptNumber(), reason, now));
        } else if (IssuanceOutcomes.REJECTED_EXPIRED.equals(outcome)) {
            events.publish(DomainEventRoutingKeys.PAYMENT_CODI_FAILED, new PaymentCodiFailedEvent(
                    PaymentEventIds.eventId(command.commandId(), FAILED), command.clinicId(), command.requestId(),
                    PaymentEventIds.intentIdFor(command.commandId()), 1, reason, now));
        }
    }

    private static String rejectionOutcome(CreateOutcome outcome) {
        return switch (outcome) {
            case ATTEMPT_EXISTS -> IssuanceOutcomes.REJECTED_ATTEMPT_EXISTS;
            case INTENT_ID_IN_USE, SOURCE_EVENT_EXISTS -> IssuanceOutcomes.REJECTED_INTENT_ID_IN_USE;
            default -> IssuanceOutcomes.REJECTED_LIVE_INTENT;
        };
    }

    private static String rejectionReason(CreateOutcome outcome) {
        return switch (outcome) {
            case ATTEMPT_EXISTS -> IssuanceReasons.ATTEMPT_ALREADY_EXISTS;
            case INTENT_ID_IN_USE, SOURCE_EVENT_EXISTS -> IssuanceReasons.INTENT_ID_IN_USE;
            default -> IssuanceReasons.LIVE_INTENT_EXISTS;
        };
    }
}
