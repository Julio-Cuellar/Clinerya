package com.jclinical.payments.domain.issuance.async;

import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.core.events.PaymentCodiFailedEvent;
import com.jclinical.core.events.PaymentCodiIssuedEvent;
import com.jclinical.core.events.PaymentCodiSuspendedEvent;
import com.jclinical.payments.domain.account.ClinicPeyAccount;
import com.jclinical.payments.domain.account.ClinicPeyAccountPort;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort.Decision;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort.PreQrRequest;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort.PreQrResponse;
import com.jclinical.payments.domain.fraud.FraudContractIds;
import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import com.jclinical.payments.domain.issuance.*;
import com.jclinical.payments.domain.pey.*;
import com.jclinical.payments.domain.policy.DepositPolicy;
import com.jclinical.payments.domain.policy.DepositPolicyPort;
import com.jclinical.payments.domain.tx.Atomic;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/** Procesa un lease; ningún trabajo posterior a {@code CALL_STARTED} vuelve a ejecutarse. */
public final class IssuanceWorker {
    private static final System.Logger LOG = System.getLogger(IssuanceWorker.class.getName());
    private static final Pattern SAFE_CODE = Pattern.compile("^[A-Z][A-Z0-9_]{0,63}$");
    private final IssuanceStore issuance;
    private final IssuanceJobStore jobs;
    private final IssuanceReceiptStore receipts;
    private final ClinicPeyAccountPort accounts;
    private final DepositPolicyPort policies;
    private final FraudAssessmentPort fraud;
    private final PreQrSignalsPort signals;
    private final HoldRenewalPort holds;
    private final PeyClientProvider peyClients;
    private final DomainEventPublisherPort events;
    private final Atomic atomic;
    private final IssuanceSettings settings;
    private final AsyncIssuanceSettings asyncSettings;
    private final IssuanceMetricsPort metrics;
    private final Clock clock;

    public IssuanceWorker(IssuanceStore issuance, IssuanceJobStore jobs, IssuanceReceiptStore receipts,
                          ClinicPeyAccountPort accounts, DepositPolicyPort policies, FraudAssessmentPort fraud,
                          PreQrSignalsPort signals, HoldRenewalPort holds, PeyClientProvider peyClients,
                          DomainEventPublisherPort events, Atomic atomic, IssuanceSettings settings,
                          AsyncIssuanceSettings asyncSettings, IssuanceMetricsPort metrics, Clock clock) {
        this.issuance = Objects.requireNonNull(issuance);
        this.jobs = Objects.requireNonNull(jobs);
        this.receipts = Objects.requireNonNull(receipts);
        this.accounts = Objects.requireNonNull(accounts);
        this.policies = Objects.requireNonNull(policies);
        this.fraud = Objects.requireNonNull(fraud);
        this.signals = Objects.requireNonNull(signals);
        this.holds = Objects.requireNonNull(holds);
        this.peyClients = Objects.requireNonNull(peyClients);
        this.events = Objects.requireNonNull(events);
        this.atomic = Objects.requireNonNull(atomic);
        this.settings = Objects.requireNonNull(settings);
        this.asyncSettings = Objects.requireNonNull(asyncSettings);
        this.metrics = Objects.requireNonNull(metrics);
        this.clock = Objects.requireNonNull(clock);
    }

    /** Procesa un lease con fencing; transacciones solo rodean operaciones locales y la barrera. */
    public void process(LeasedJob lease) {
        Objects.requireNonNull(lease, "lease");
        IssuanceJob job = lease.job();
        Optional<IssuanceIntent> found = issuance.findById(job.intentId());
        if (found.isEmpty()) {
            review(lease, IssuanceReasons.INTENT_ID_IN_USE);
            return;
        }
        IssuanceIntent intent = found.get();
        if (!snapshotMatches(job, intent)) {
            review(lease, IssuanceReasons.INTENT_ID_IN_USE);
            return;
        }
        if (intent.status() == PaymentIntentStatus.QUEUED) {
            if (!atomic.run(() -> jobs.heartbeat(job.intentId(), lease.leaseOwner(), lease.leaseGeneration(),
                    clock.instant().plus(asyncSettings.lease()))
                    && issuance.casStatus(job.intentId(), PaymentIntentStatus.QUEUED,
                    PaymentIntentStatus.ASSESSING, null))) return;
            intent = intent.withStatus(PaymentIntentStatus.ASSESSING);
        } else if (intent.status() != PaymentIntentStatus.ASSESSING) {
            // Recovery after the irreversible barrier is handled by B12/operator; never send another POST.
            return;
        }
        if (!clock.instant().isBefore(job.acceptanceDeadline())) {
            fail(lease, intent, IssuanceReasons.HOLD_EXPIRED);
            return;
        }
        PeyChargeMode channel = PeyChargeMode.valueOf(job.channel());
        if (channel == PeyChargeMode.PUSH) {
            // The immutable job snapshot intentionally contains no phone number; async push needs a separate safe design.
            fail(lease, intent, IssuanceReasons.PUSH_PHONE_MISSING);
            return;
        }
        Optional<ClinicPeyAccount> account = accounts.findByClinic(job.clinicId()).filter(ClinicPeyAccount::active);
        if (account.isEmpty()) { fail(lease, intent, IssuanceReasons.PEY_ACCOUNT_NOT_CONFIGURED); return; }
        Optional<DepositPolicy> policy = policies.findByClinic(job.clinicId());
        if (policy.isEmpty()) { fail(lease, intent, IssuanceReasons.DEPOSIT_POLICY_MISSING); return; }
        if (job.amountCents() > settings.limits().maxChargeCents()) {
            fail(lease, intent, IssuanceReasons.AMOUNT_EXCEEDS_LIMIT); return;
        }
        long ttl = clampTtlSeconds(policy.get().qrTtl());
        PreQrRequest request = preQrRequest(job);
        PreQrResponse response;
        try {
            response = fraud.assessPreQr(request);
        } catch (RuntimeException ex) {
            fail(lease, intent, IssuanceReasons.ANTIFRAUD_ERROR); return;
        }
        if (!response.decision().equals(Decision.ALLOW)) {
            atomic.run(() -> {
                issuance.recordPreQrReview(job.intentId(), job.clinicId(), request.requestId(), response);
                return null;
            });
            fail(lease, intent, response.decision() == Decision.REVIEW
                    ? IssuanceReasons.RISK_REVIEW : IssuanceReasons.RISK_BLOCKED);
            return;
        }

        // Keep ownership alive across antifraud/Agenda work; a lost lease must stop before the barrier.
        if (!heartbeat(lease)) return;
        Instant requestedHold = clock.instant().plusSeconds(ttl).plus(settings.holdMargin());
        HoldRenewalPort.HoldRenewal renewal;
        try {
            renewal = holds.renew(job.clinicId(), job.holdId(), requestedHold);
        } catch (RuntimeException ex) {
            fail(lease, intent, IssuanceReasons.HOLD_RENEWAL_ERROR); return;
        }
        if (renewal instanceof HoldRenewalPort.HoldRenewal.Rejected) {
            fail(lease, intent, IssuanceReasons.HOLD_UNAVAILABLE); return;
        }
        Instant holdExpiresAt = ((HoldRenewalPort.HoldRenewal.Renewed) renewal).expiresAt();
        long expirationSeconds = Math.min(ttl, Duration.between(clock.instant(), holdExpiresAt).toSeconds());
        if (expirationSeconds < IssuanceSettings.MIN_QR_TTL_SECONDS) {
            fail(lease, intent, IssuanceReasons.HOLD_TOO_SHORT); return;
        }
        Instant callStartedAt = clock.instant();
        Instant conservativeExpiry = callStartedAt.plusSeconds(expirationSeconds);
        if (!jobs.recordBounds(job.intentId(), lease.leaseOwner(), lease.leaseGeneration(), holdExpiresAt,
                conservativeExpiry)) return;

        PeyClient pey;
        try { pey = peyClients.forClinic(job.clinicId()); }
        catch (RuntimeException ex) { fail(lease, intent, IssuanceReasons.PEY_ACCOUNT_NOT_CONFIGURED); return; }
        PeyChargeRequest chargeRequest;
        try {
            chargeRequest = new PeyChargeRequest(job.intentId(), job.amountCents(), channel,
                    account.get().peyAccountRef(), settings.concept(), Math.toIntExact(expirationSeconds), null);
        } catch (RuntimeException ex) { fail(lease, intent, IssuanceReasons.INVALID_CHARGE_REQUEST); return; }

        try {
            atomic.run(() -> {
                if (!issuance.casStatus(job.intentId(), PaymentIntentStatus.ASSESSING,
                        PaymentIntentStatus.ISSUING, null)) throw new BarrierLost();
                if (!jobs.markCallStarted(job.intentId(), lease.leaseOwner(), lease.leaseGeneration(),
                        callStartedAt, clock.instant())) throw new BarrierLost();
                return null;
            });
        } catch (BarrierLost lost) { return; }

        long startNanos = System.nanoTime();
        PeyChargeResult result;
        try { result = pey.createCharge(chargeRequest); }
        catch (RuntimeException ex) {
            LOG.log(System.Logger.Level.WARNING, "createCharge intent {0} fallo ({1}); resultado UNKNOWN",
                    job.intentId(), ex.getClass().getSimpleName());
            result = new PeyChargeResult.Unknown();
        }
        metrics.chargeCall(Duration.ofNanos(System.nanoTime() - startNanos),
                result instanceof PeyChargeResult.Accepted ? "ACCEPTED"
                        : result instanceof PeyChargeResult.Rejected ? "REJECTED" : "UNKNOWN");
        settle(lease, intent, result, holdExpiresAt, conservativeExpiry);
    }

    /** Cierra READY vencidos con CAS, fallando el intent y publicando evento en una sola transacción local. */
    public int sweepExpiredBeforeStart(int limit) {
        int closed = 0;
        Instant now = clock.instant();
        for (UUID intentId : jobs.findExpiredBeforeStart(now, limit)) {
            try {
                boolean didClose = atomic.run(() -> {
                    if (!jobs.closeExpiredBeforeStart(intentId, now)) return false;
                    Optional<IssuanceIntent> found = issuance.findById(intentId);
                    if (found.isEmpty() || !issuance.casStatus(intentId, PaymentIntentStatus.QUEUED,
                            PaymentIntentStatus.ISSUE_FAILED, IssuanceReasons.ACCEPTANCE_DEADLINE_EXPIRED)) {
                        throw new ExpiredJobRace();
                    }
                    IssuanceIntent intent = found.get();
                    events.publish(DomainEventRoutingKeys.PAYMENT_CODI_FAILED, new PaymentCodiFailedEvent(
                            PaymentEventIds.eventId(intent.id(), "failed"), intent.clinicId(), intent.requestId(),
                            intent.id(), intent.attemptNumber(), IssuanceReasons.ACCEPTANCE_DEADLINE_EXPIRED, now));
                    return true;
                });
                if (didClose) closed++;
            } catch (ExpiredJobRace race) {
                // The transaction rolls back the job CAS if a worker already claimed it or state changed.
            }
        }
        return closed;
    }

    private static final class ExpiredJobRace extends RuntimeException { }

    private void settle(LeasedJob lease, IssuanceIntent intent, PeyChargeResult result, Instant holdExpiresAt,
                        Instant conservativeExpiry) {
        if (result instanceof PeyChargeResult.Accepted accepted) {
            PeyCharge charge = accepted.charge();
            Instant expiry = charge.expiresAt() == null || conservativeExpiry.isBefore(charge.expiresAt())
                    ? conservativeExpiry : charge.expiresAt();
            IssuanceReceipt receipt = new IssuanceReceipt(intent.id(), charge.chargeId(), charge.qrPayload(),
                    charge.qrImagePng(), expiry, clock.instant(), responseHash(charge, expiry));
            IssuanceReceiptStore.SaveResult saved = receipts.save(receipt);
            if (saved == IssuanceReceiptStore.SaveResult.DUPLICATE) return;
            if (saved == IssuanceReceiptStore.SaveResult.CONFLICT) {
                markReview(intent.id(), IssuanceReasons.PEY_UNKNOWN);
                metrics.lateReceipt("CONFLICT");
                return;
            }
            boolean lateReceipt = issuance.findById(intent.id())
                    .map(current -> current.status() == PaymentIntentStatus.UNKNOWN).orElse(false);
            boolean margin = clock.instant().plus(asyncSettings.minDeliveryMargin()).isBefore(expiry)
                    && clock.instant().isBefore(holdExpiresAt);
            boolean issued = false;
            if (margin) {
                issued = atomic.run(() -> {
                    Optional<IssuanceIntent> current = issuance.findById(intent.id());
                    if (current.isEmpty()) return false;
                    boolean marked;
                    if (current.get().status() == PaymentIntentStatus.ISSUING) {
                        marked = issuance.markIssued(intent.id(), charge.chargeId(), expiry, charge.qrPayload(), charge.qrImagePng());
                        if (!marked && issuance.findById(intent.id())
                                .filter(latest -> latest.status() == PaymentIntentStatus.UNKNOWN).isPresent()) {
                            marked = issuance.markIssuedFromUnknown(intent.id(), charge.chargeId(), expiry,
                                    charge.qrPayload(), charge.qrImagePng());
                        }
                    } else if (current.get().status() == PaymentIntentStatus.UNKNOWN) {
                        marked = issuance.markIssuedFromUnknown(intent.id(), charge.chargeId(), expiry,
                                charge.qrPayload(), charge.qrImagePng());
                    } else return false;
                    if (marked) {
                        events.publish(DomainEventRoutingKeys.PAYMENT_CODI_ISSUED, new PaymentCodiIssuedEvent(
                                PaymentEventIds.eventId(intent.id(), "issued"), intent.clinicId(), intent.requestId(),
                                intent.id(), intent.attemptNumber(), expiry, clock.instant()));
                        jobs.complete(intent.id(), lease.leaseOwner(), lease.leaseGeneration());
                    }
                    return marked;
                });
            }
            if (issued) {
            } else {
                markReview(intent.id(), IssuanceReasons.PEY_UNKNOWN);
                metrics.deliverySuppressed(margin ? "STATE_CHANGED" : "INSUFFICIENT_MARGIN");
            }
            if (lateReceipt) metrics.lateReceipt(saved.name());
            return;
        }
        if (result instanceof PeyChargeResult.Rejected rejected) {
            String reason = safeCode(rejected.reasonCode());
            atomic.run(() -> {
                if (issuance.casStatus(intent.id(), PaymentIntentStatus.ISSUING,
                        PaymentIntentStatus.ISSUE_FAILED, reason)) {
                    events.publish(DomainEventRoutingKeys.PAYMENT_CODI_FAILED, new PaymentCodiFailedEvent(
                            PaymentEventIds.eventId(intent.id(), "failed"), intent.clinicId(), intent.requestId(),
                            intent.id(), intent.attemptNumber(), reason, clock.instant()));
                }
                jobs.complete(intent.id(), lease.leaseOwner(), lease.leaseGeneration());
                return null;
            });
            return;
        }
        atomic.run(() -> {
            boolean changed = issuance.casStatus(intent.id(), PaymentIntentStatus.ISSUING,
                    PaymentIntentStatus.UNKNOWN, null);
            if (changed) events.publish(DomainEventRoutingKeys.PAYMENT_CODI_SUSPENDED,
                    new PaymentCodiSuspendedEvent(PaymentEventIds.eventId(intent.id(), "suspended"),
                            intent.clinicId(), intent.requestId(), intent.id(), intent.attemptNumber(),
                            IssuanceReasons.PEY_UNKNOWN, clock.instant()));
            jobs.complete(intent.id(), lease.leaseOwner(), lease.leaseGeneration());
            return changed;
        });
        metrics.unknown();
    }

    private boolean heartbeat(LeasedJob lease) {
        return jobs.heartbeat(lease.job().intentId(), lease.leaseOwner(), lease.leaseGeneration(),
                clock.instant().plus(asyncSettings.lease()));
    }

    private void fail(LeasedJob lease, IssuanceIntent intent, String reason) {
        atomic.run(() -> {
            if (!jobs.heartbeat(intent.id(), lease.leaseOwner(), lease.leaseGeneration(),
                    clock.instant().plus(asyncSettings.lease()))) return null;
            PaymentIntentStatus expected = intent.status();
            if ((expected == PaymentIntentStatus.QUEUED || expected == PaymentIntentStatus.ASSESSING)
                    && issuance.casStatus(intent.id(), expected, PaymentIntentStatus.ISSUE_FAILED, reason)) {
                events.publish(DomainEventRoutingKeys.PAYMENT_CODI_FAILED, new PaymentCodiFailedEvent(
                        PaymentEventIds.eventId(intent.id(), "failed"), intent.clinicId(), intent.requestId(),
                        intent.id(), intent.attemptNumber(), reason, clock.instant()));
            }
            jobs.complete(intent.id(), lease.leaseOwner(), lease.leaseGeneration());
            return null;
        });
    }

    private void review(LeasedJob lease, String code) {
        jobs.markNeedsReview(lease.job().intentId(), code);
        metrics.deliverySuppressed(code);
    }

    private void markReview(UUID intentId, String code) {
        atomic.run(() -> { jobs.markNeedsReview(intentId, code); return null; });
    }

    private boolean snapshotMatches(IssuanceJob job, IssuanceIntent intent) {
        return job.intentId().equals(intent.id()) && job.clinicId().equals(intent.clinicId())
                && job.requestId().equals(intent.requestId()) && job.holdId().equals(intent.holdId())
                && job.doctorStaffId().equals(intent.doctorStaffId())
                && job.attemptNumber() == intent.attemptNumber() && job.amountCents() == intent.amountCents()
                && job.channel().equals(intent.channel().name()) && job.maxReissues() == intent.maxReissues()
                && job.patientHmac().equals(intent.patientHmac()) && job.patientHmacKid().equals(intent.patientHmacKid());
    }

    private PreQrRequest preQrRequest(IssuanceJob job) {
        Instant now = clock.instant();
        return new PreQrRequest("1.0", FraudContractIds.preQrRequestId(job.intentId()), "PRE_QR", job.clinicId(),
                job.intentId(), FraudAssessmentPort.Channel.QR, job.amountCents(), job.amountCents(), "MXN",
                job.attemptNumber(), job.maxReissues(), job.patientHmac(),
                signals.signals(job.clinicId(), job.patientHmac(), job.intentId(), now), now.atOffset(ZoneOffset.UTC));
    }

    private long clampTtlSeconds(Duration policyTtl) {
        long max = Math.max(settings.limits().maxQrTtl().toSeconds(), IssuanceSettings.MIN_QR_TTL_SECONDS);
        return Math.max(IssuanceSettings.MIN_QR_TTL_SECONDS, Math.min(policyTtl.toSeconds(), max));
    }

    private static String safeCode(String code) {
        return code != null && SAFE_CODE.matcher(code).matches() ? code : IssuanceReasons.PEY_REJECTED;
    }

    private static String responseHash(PeyCharge charge, Instant expiry) {
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            digest.update(charge.chargeId().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            digest.update(charge.qrPayload().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            if (charge.qrImagePng() != null) digest.update(charge.qrImagePng());
            digest.update(expiry.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest.digest());
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException("SHA-256 unavailable"); }
    }

    private static final class BarrierLost extends RuntimeException { }
}
