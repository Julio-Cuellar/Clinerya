package com.jclinical.payments.domain.issuance;

import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.core.events.PaymentCodiFailedEvent;
import com.jclinical.core.events.PaymentCodiIssuedEvent;
import com.jclinical.core.events.PaymentCodiSuspendedEvent;
import com.jclinical.core.events.PaymentRetryRejectedEvent;
import com.jclinical.payments.domain.account.ClinicPeyAccount;
import com.jclinical.payments.domain.account.ClinicPeyAccountPort;
import com.jclinical.payments.domain.account.PeyAccountNotConfiguredException;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort.Decision;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort.PreQrRequest;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort.PreQrResponse;
import com.jclinical.payments.domain.fraud.FraudContractIds;
import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import com.jclinical.payments.domain.pey.PeyCharge;
import com.jclinical.payments.domain.pey.PeyChargeMode;
import com.jclinical.payments.domain.pey.PeyChargeRequest;
import com.jclinical.payments.domain.pey.PeyChargeResult;
import com.jclinical.payments.domain.pey.PeyClient;
import com.jclinical.payments.domain.pey.PeyClientProvider;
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

/**
 * B6 + B6b: del evento {@code request.resolved(PAYMENT_REQUIRED)} o del comando {@code payment.retry.requested} al
 * cobro CoDi emitido en Pey, siguiendo §3, §4 y §6.1 del plan CLINYA-2 v4.19.
 *
 * <pre>
 *  TX1  reclamar comando (consumed_commands) → ¿vencido? → leer paciente → crear intent ASSESSING   [commit]
 *       (sin TX) config local y cliente Pey de la clínica → PRE_QR (antifraude)
 *  TX2  registrar PRE_QR + CAS ASSESSING→ISSUING | ISSUE_FAILED + failed                              [commit]
 *       (sin TX) renewHold en Agenda → (sin TX) PeyClient.createCharge
 *  TX3  CAS ISSUING→ISSUED | ISSUE_FAILED | UNKNOWN | CANCELLED + evento                             [commit]
 * </pre>
 *
 * <p><b>Orden de transacciones (§6.1):</b> ninguna fila de Payments queda bloqueada durante la llamada a Agenda ni
 * a Pey: cada fase escribe en su propia transaccion corta y la cierra antes de llamar a nadie. El estado ambiguo de
 * una llamada externa se modela con {@code UNKNOWN}, no con una transaccion larga.
 *
 * <p><b>Idempotencia (E5, F-02):</b> el comando se reclama con {@code INSERT … ON CONFLICT} en
 * {@code payments.consumed_commands} <em>antes</em> de mirar la caducidad, de modo que la reentrega tardia de un
 * evento ya procesado no emite un {@code failed} sobre una solicitud con intent vivo. Un replay devuelve el mismo
 * {@code outcome} y reemite exactamente los mismos eventos (ids deterministas); solo reanuda el flujo si el intent
 * sigue en {@code ASSESSING} (aun no se llamo a nadie). Un intent en {@code ISSUING} jamas se reanuda aqui: pudo
 * haberse llamado a Pey y lo resuelve B12 ({@code ISSUING→UNKNOWN}).
 *
 * <p><b>Sin reemision ciega:</b> un timeout, 5xx o respuesta ambigua de Pey deja el intent en {@code UNKNOWN} y se
 * publica {@code suspended}; nunca se reintenta la emision. El {@code metadata.intentId} que viaja a Pey permite que
 * el webhook lo resuelva.
 *
 * <p><b>Dinero:</b> centavos {@code long} de extremo a extremo; la conversion a pesos ocurre solo en el cliente de
 * Pey. <b>Tiempo:</b> instantes UTC y el reloj inyectado. <b>Privacidad (I9):</b> ni el paciente, ni su celular, ni
 * el texto del QR llegan a logs, eventos o mensajes de error.
 */
public class CodiIssuanceService {

    private static final System.Logger LOG = System.getLogger(CodiIssuanceService.class.getName());
    private static final Pattern SAFE_CODE = Pattern.compile("^[A-Z][A-Z0-9_]{0,63}$");
    private static final String PURPOSE_ISSUED = "issued";
    private static final String PURPOSE_FAILED = "failed";
    private static final String PURPOSE_SUSPENDED = "suspended";
    private static final String PURPOSE_RETRY_REJECTED = "retry.rejected";

    private final IssuanceStore store;
    private final PayerContactPort contacts;
    private final PatientPseudonymizer pseudonymizer;
    private final ClinicPeyAccountPort accounts;
    private final DepositPolicyPort policies;
    private final FraudAssessmentPort fraud;
    private final PreQrSignalsPort signals;
    private final HoldRenewalPort holds;
    private final PeyClientProvider peyClients;
    private final DomainEventPublisherPort events;
    private final Atomic atomic;
    private final IssuanceSettings settings;
    private final Clock clock;

    public CodiIssuanceService(IssuanceStore store, PayerContactPort contacts, PatientPseudonymizer pseudonymizer,
                               ClinicPeyAccountPort accounts, DepositPolicyPort policies, FraudAssessmentPort fraud,
                               PreQrSignalsPort signals, HoldRenewalPort holds, PeyClientProvider peyClients,
                               DomainEventPublisherPort events, Atomic atomic, IssuanceSettings settings, Clock clock) {
        this.store = Objects.requireNonNull(store, "store");
        this.contacts = Objects.requireNonNull(contacts, "contacts");
        this.pseudonymizer = Objects.requireNonNull(pseudonymizer, "pseudonymizer");
        this.accounts = Objects.requireNonNull(accounts, "accounts");
        this.policies = Objects.requireNonNull(policies, "policies");
        this.fraud = Objects.requireNonNull(fraud, "fraud");
        this.signals = Objects.requireNonNull(signals, "signals");
        this.holds = Objects.requireNonNull(holds, "holds");
        this.peyClients = Objects.requireNonNull(peyClients, "peyClients");
        this.events = Objects.requireNonNull(events, "events");
        this.atomic = Objects.requireNonNull(atomic, "atomic");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Procesa una orden de emision. Llamar SIN una transaccion abierta: el servicio abre y cierra las suyas y hace las
     * llamadas externas fuera de ellas.
     *
     * @throws IllegalStateException si falta un dato que solo Automation tiene (la solicitud o su paciente): no se
     *         persiste nada y el listener reintenta
     * @throws RuntimeException ante un error tecnico de base de datos: el listener reintenta y despues va a la DLQ
     */
    public IssuanceReport handle(IssuanceCommand command) {
        Objects.requireNonNull(command, "command");
        Prepared prepared = atomic.run(() -> prepare(command));
        if (prepared.intent == null) {
            return prepared.report;
        }
        PaymentIntentStatus finalStatus = issue(command, prepared.intent, prepared.phone);
        return new IssuanceReport(prepared.report.outcome(), prepared.report.replay(), finalStatus);
    }

    // ---------------------------------------------------------------- TX1

    private Prepared prepare(IssuanceCommand command) {
        if (!store.claimCommand(command.commandId(), command.requestId())) {
            return replay(command);
        }
        if (clock.instant().isAfter(command.validUntil())) {
            reject(command, IssuanceOutcomes.REJECTED_EXPIRED, PaymentCodiFailedEvent.REQUEST_EXPIRED);
            return Prepared.done(IssuanceOutcomes.REJECTED_EXPIRED, false);
        }
        PayerContact payer = contacts.find(command.clinicId(), command.requestId()).orElseThrow(
                () -> new IllegalStateException("La solicitud de pago no existe o no tiene paciente"));
        IssuanceIntent intent = new IssuanceIntent(command.intentId(), command.clinicId(), command.doctorStaffId(),
                command.requestId(), command.holdId(), command.attemptNumber(), command.depositCents(),
                settings.channel(), settings.maxReissues(),
                pseudonymizer.pseudonym(command.clinicId(), payer.patientId()), pseudonymizer.keyId(),
                PaymentIntentStatus.ASSESSING);
        CreateOutcome created = store.createIntent(intent, payer.patientId(), command.commandId());
        if (created == CreateOutcome.CREATED) {
            store.resolveCommand(command.commandId(), IssuanceOutcomes.CREATED, null);
            return new Prepared(new IssuanceReport(IssuanceOutcomes.CREATED, false, PaymentIntentStatus.ASSESSING),
                    intent, phoneFor(payer));
        }
        String outcome = rejectionOutcome(created);
        reject(command, outcome, rejectionReason(created));
        return Prepared.done(outcome, false);
    }

    private Prepared replay(IssuanceCommand command) {
        ConsumedCommand consumed = store.findCommand(command.commandId()).orElseThrow(
                () -> new IllegalStateException("El comando reclamado no es visible; se reintentara"));
        String outcome = consumed.outcome();
        if (IssuanceOutcomes.CREATED.equals(outcome)) {
            Optional<IssuanceIntent> existing = store.findBySourceEvent(command.commandId());
            if (existing.isPresent() && existing.get().status() == PaymentIntentStatus.ASSESSING) {
                // Aun no se llamo a nadie: reanudar PRE_QR es idempotente (requestId = UUIDv5(intentId)).
                PayerContact payer = contacts.find(command.clinicId(), command.requestId()).orElseThrow(
                        () -> new IllegalStateException("La solicitud de pago no existe o no tiene paciente"));
                return new Prepared(new IssuanceReport(outcome, true, PaymentIntentStatus.ASSESSING), existing.get(),
                        phoneFor(payer));
            }
            return Prepared.done(outcome, true, existing.map(IssuanceIntent::status).orElse(null));
        }
        // Rechazo ya decidido: se reemite el mismo evento idempotente y nunca se crea el intent.
        publishRejection(command, outcome, consumed.reason());
        return Prepared.done(outcome, true);
    }

    private String phoneFor(PayerContact payer) {
        return settings.channel() == PeyChargeMode.PUSH ? payer.phoneNumber() : null;
    }

    private void reject(IssuanceCommand command, String outcome, String reason) {
        store.resolveCommand(command.commandId(), outcome, reason);
        publishRejection(command, outcome, reason);
    }

    private void publishRejection(IssuanceCommand command, String outcome, String reason) {
        Instant now = clock.instant();
        if (command.kind() == IssuanceKind.RETRY_REQUESTED) {
            events.publish(DomainEventRoutingKeys.PAYMENT_RETRY_REJECTED, new PaymentRetryRejectedEvent(
                    PaymentEventIds.eventId(command.commandId(), PURPOSE_RETRY_REJECTED), command.clinicId(),
                    command.requestId(), command.intentId(), command.attemptNumber(), reason, now));
        } else if (IssuanceOutcomes.REJECTED_EXPIRED.equals(outcome)) {
            // N-27: un request.resolved siempre inicia el intento 1; el intentId determinista nunca existe en Payments.
            events.publish(DomainEventRoutingKeys.PAYMENT_CODI_FAILED, new PaymentCodiFailedEvent(
                    PaymentEventIds.eventId(command.commandId(), PURPOSE_FAILED), command.clinicId(),
                    command.requestId(), PaymentEventIds.intentIdFor(command.commandId()), 1, reason, now));
        } else {
            LOG.log(System.Logger.Level.WARNING,
                    "request.resolved {0}: la solicitud {1} ya tiene un intent vivo o el intento existe ({2}); no se crea otro",
                    command.commandId(), command.requestId(), outcome);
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

    // ---------------------------------------------------------------- emision (TX2, Agenda, Pey, TX3)

    private PaymentIntentStatus issue(IssuanceCommand command, IssuanceIntent intent, String phone) {
        Optional<ClinicPeyAccount> account = accounts.findByClinic(intent.clinicId()).filter(ClinicPeyAccount::active);
        if (account.isEmpty()) {
            return failAssessing(command, intent, IssuanceReasons.PEY_ACCOUNT_NOT_CONFIGURED, null);
        }
        PeyClient pey;
        try {
            pey = peyClients.forClinic(intent.clinicId());
        } catch (PeyAccountNotConfiguredException missing) {
            return failAssessing(command, intent, IssuanceReasons.PEY_ACCOUNT_NOT_CONFIGURED, null);
        }
        Optional<DepositPolicy> policy = policies.findByClinic(intent.clinicId());
        if (policy.isEmpty()) {
            return failAssessing(command, intent, IssuanceReasons.DEPOSIT_POLICY_MISSING, null);
        }
        if (intent.amountCents() > settings.limits().maxChargeCents()) {
            return failAssessing(command, intent, IssuanceReasons.AMOUNT_EXCEEDS_LIMIT, null);
        }
        if (settings.channel() == PeyChargeMode.PUSH && (phone == null || !phone.matches("[0-9]{10}"))) {
            return failAssessing(command, intent, IssuanceReasons.PUSH_PHONE_MISSING, null);
        }
        long qrTtl = clampTtlSeconds(policy.get().qrTtl());

        PreQrResponse response;
        try {
            response = fraud.assessPreQr(preQrRequest(intent));
        } catch (RuntimeException failure) {
            LOG.log(System.Logger.Level.WARNING, "PRE_QR del intent {0} fallo ({1}); se cierra la emision",
                    intent.id(), failure.getClass().getSimpleName());
            return failAssessing(command, intent, IssuanceReasons.ANTIFRAUD_ERROR, null);
        }
        if (response.decision() != Decision.ALLOW) {
            String reason = response.decision() == Decision.REVIEW ? IssuanceReasons.RISK_REVIEW
                    : IssuanceReasons.RISK_BLOCKED;
            return failAssessing(command, intent, reason, response);
        }
        Boolean moved = atomic.run(() -> {
            store.recordPreQrReview(intent.id(), intent.clinicId(), preQrRequestId(intent), response);
            return store.casStatus(intent.id(), PaymentIntentStatus.ASSESSING, PaymentIntentStatus.ISSUING, null);
        });
        if (!moved) {
            // Otro consumidor (o B12) ya movio el intent: solo quien gana el CAS produce efectos.
            return PaymentIntentStatus.ASSESSING;
        }

        // ISSUING ya esta confirmado y la TX cerrada: lo que sigue no sostiene ninguna fila de Payments.
        Instant requestedHold = clock.instant().plusSeconds(qrTtl).plus(settings.holdMargin());
        HoldRenewalPort.HoldRenewal renewal;
        try {
            renewal = holds.renew(intent.clinicId(), intent.holdId(), requestedHold);
        } catch (RuntimeException failure) {
            LOG.log(System.Logger.Level.WARNING, "renewHold del intent {0} fallo ({1}); no se emite a Pey",
                    intent.id(), failure.getClass().getSimpleName());
            return failIssuing(command, intent, IssuanceReasons.HOLD_RENEWAL_ERROR);
        }
        if (renewal instanceof HoldRenewalPort.HoldRenewal.Rejected) {
            boolean expired = !clock.instant().isBefore(command.validUntil());
            return failIssuing(command, intent,
                    expired ? IssuanceReasons.HOLD_EXPIRED : IssuanceReasons.HOLD_UNAVAILABLE);
        }
        Instant holdExpiresAt = ((HoldRenewalPort.HoldRenewal.Renewed) renewal).expiresAt();
        long holdSeconds = Duration.between(clock.instant(), holdExpiresAt).toSeconds();
        long expirationSeconds = Math.min(qrTtl, holdSeconds);
        if (expirationSeconds < IssuanceSettings.MIN_QR_TTL_SECONDS) {
            return failIssuing(command, intent, IssuanceReasons.HOLD_TOO_SHORT);
        }

        PeyChargeRequest charge;
        try {
            charge = new PeyChargeRequest(intent.id(), intent.amountCents(), intent.channel(),
                    account.get().peyAccountRef(), settings.concept(), (int) expirationSeconds,
                    intent.channel() == PeyChargeMode.PUSH ? phone : null);
        } catch (IllegalArgumentException invalid) {
            return failIssuing(command, intent, IssuanceReasons.INVALID_CHARGE_REQUEST);
        }
        PeyChargeResult result;
        try {
            result = pey.createCharge(charge);
        } catch (RuntimeException failure) {
            LOG.log(System.Logger.Level.WARNING, "createCharge del intent {0} lanzo {1}: se trata como UNKNOWN",
                    intent.id(), failure.getClass().getSimpleName());
            result = new PeyChargeResult.Unknown();
        }
        return settle(command, intent, result, holdExpiresAt, expirationSeconds);
    }

    private PaymentIntentStatus settle(IssuanceCommand command, IssuanceIntent intent, PeyChargeResult result,
                                       Instant holdExpiresAt, long expirationSeconds) {
        return atomic.run(() -> {
            if (result instanceof PeyChargeResult.Accepted accepted) {
                return settleAccepted(command, intent, accepted.charge(), holdExpiresAt, expirationSeconds);
            }
            if (result instanceof PeyChargeResult.Rejected rejected) {
                String reason = safeCode(rejected.reasonCode());
                if (store.casStatus(intent.id(), PaymentIntentStatus.ISSUING, PaymentIntentStatus.ISSUE_FAILED, reason)) {
                    publishFailed(intent, reason);
                }
                return PaymentIntentStatus.ISSUE_FAILED;
            }
            if (store.casStatus(intent.id(), PaymentIntentStatus.ISSUING, PaymentIntentStatus.UNKNOWN, null)) {
                publishSuspended(intent, IssuanceReasons.PEY_UNKNOWN);
            }
            return PaymentIntentStatus.UNKNOWN;
        });
    }

    private PaymentIntentStatus settleAccepted(IssuanceCommand command, IssuanceIntent intent, PeyCharge charge,
                                               Instant holdExpiresAt, long expirationSeconds) {
        Instant chargeExpiresAt = charge.expiresAt() != null ? charge.expiresAt()
                : clock.instant().plusSeconds(expirationSeconds);
        if (chargeExpiresAt.isAfter(holdExpiresAt)) {
            // D-2: el cargo existe, asi que CANCELLED (nunca ISSUE_FAILED) y a conciliacion; no se renueva otra vez.
            if (store.markCancelledWithCharge(intent.id(), charge.chargeId(), chargeExpiresAt, charge.qrPayload(),
                    IssuanceReasons.CHARGE_EXCEEDS_HOLD)) {
                publishSuspended(intent, IssuanceReasons.CHARGE_EXCEEDS_HOLD);
                return PaymentIntentStatus.CANCELLED;
            }
            return persistOnUnknown(intent, charge, chargeExpiresAt);
        }
        if (store.markIssued(intent.id(), charge.chargeId(), chargeExpiresAt, charge.qrPayload(), charge.qrImagePng())) {
            events.publish(DomainEventRoutingKeys.PAYMENT_CODI_ISSUED, new PaymentCodiIssuedEvent(
                    PaymentEventIds.eventId(intent.id(), PURPOSE_ISSUED), intent.clinicId(), intent.requestId(),
                    intent.id(), intent.attemptNumber(), chargeExpiresAt, clock.instant()));
            return PaymentIntentStatus.ISSUED;
        }
        return persistOnUnknown(intent, charge, chargeExpiresAt);
    }

    /** F-05: el CAS ISSUING→ISSUED perdio contra B12; si el intent esta en UNKNOWN se conserva el cobro de Pey. */
    private PaymentIntentStatus persistOnUnknown(IssuanceIntent intent, PeyCharge charge, Instant chargeExpiresAt) {
        if (store.attachChargeToUnknown(intent.id(), charge.chargeId(), chargeExpiresAt, charge.qrPayload())) {
            return PaymentIntentStatus.UNKNOWN;
        }
        LOG.log(System.Logger.Level.ERROR,
                "El intent {0} cambio de estado mientras Pey creaba el cobro; requiere conciliacion", intent.id());
        return PaymentIntentStatus.ISSUING;
    }

    /** {@code ASSESSING → ISSUE_FAILED} (aun no se llamo a Agenda ni a Pey) con su evento {@code failed}. */
    private PaymentIntentStatus failAssessing(IssuanceCommand command, IssuanceIntent intent, String reason,
                                              PreQrResponse review) {
        return atomic.run(() -> {
            if (review != null) {
                store.recordPreQrReview(intent.id(), intent.clinicId(), preQrRequestId(intent), review);
            }
            if (store.casStatus(intent.id(), PaymentIntentStatus.ASSESSING, PaymentIntentStatus.ISSUE_FAILED, reason)) {
                publishFailed(intent, reason);
            }
            return PaymentIntentStatus.ISSUE_FAILED;
        });
    }

    /** {@code ISSUING → ISSUE_FAILED}: probado que no existe cargo (Pey no fue llamado) con su evento {@code failed}. */
    private PaymentIntentStatus failIssuing(IssuanceCommand command, IssuanceIntent intent, String reason) {
        return atomic.run(() -> {
            if (store.casStatus(intent.id(), PaymentIntentStatus.ISSUING, PaymentIntentStatus.ISSUE_FAILED, reason)) {
                publishFailed(intent, reason);
            }
            return PaymentIntentStatus.ISSUE_FAILED;
        });
    }

    private void publishFailed(IssuanceIntent intent, String reason) {
        events.publish(DomainEventRoutingKeys.PAYMENT_CODI_FAILED, new PaymentCodiFailedEvent(
                PaymentEventIds.eventId(intent.id(), PURPOSE_FAILED), intent.clinicId(), intent.requestId(),
                intent.id(), intent.attemptNumber(), reason, clock.instant()));
    }

    private void publishSuspended(IssuanceIntent intent, String reason) {
        events.publish(DomainEventRoutingKeys.PAYMENT_CODI_SUSPENDED, new PaymentCodiSuspendedEvent(
                PaymentEventIds.eventId(intent.id(), PURPOSE_SUSPENDED), intent.clinicId(), intent.requestId(),
                intent.id(), intent.attemptNumber(), reason, clock.instant()));
    }

    private PreQrRequest preQrRequest(IssuanceIntent intent) {
        Instant now = clock.instant();
        return new PreQrRequest("1.0", preQrRequestId(intent), "PRE_QR", intent.clinicId(), intent.id(),
                intent.channel() == PeyChargeMode.PUSH ? FraudAssessmentPort.Channel.PUSH : FraudAssessmentPort.Channel.QR,
                intent.amountCents(), intent.amountCents(), "MXN", intent.attemptNumber(), intent.maxReissues(),
                intent.patientHmac(), signals.signals(intent.clinicId(), intent.patientHmac(), intent.id(), now),
                now.atOffset(ZoneOffset.UTC));
    }

    private static UUID preQrRequestId(IssuanceIntent intent) {
        return FraudContractIds.preQrRequestId(intent.id());
    }

    /** Vigencia pedida a Pey: la de la politica acotada a [360 s, maximo de Pey] (decision de B2). */
    private long clampTtlSeconds(Duration policyTtl) {
        long seconds = policyTtl.toSeconds();
        long max = Math.max(settings.limits().maxQrTtl().toSeconds(), IssuanceSettings.MIN_QR_TTL_SECONDS);
        return Math.max(IssuanceSettings.MIN_QR_TTL_SECONDS, Math.min(seconds, max));
    }

    private static String safeCode(String code) {
        return code != null && SAFE_CODE.matcher(code).matches() ? code : IssuanceReasons.PEY_REJECTED;
    }

    /** Resultado de TX1: el intent a emitir (si lo hay) y el reporte base. */
    private record Prepared(IssuanceReport report, IssuanceIntent intent, String phone) {
        static Prepared done(String outcome, boolean replay) {
            return new Prepared(new IssuanceReport(outcome, replay, null), null, null);
        }

        static Prepared done(String outcome, boolean replay, PaymentIntentStatus status) {
            return new Prepared(new IssuanceReport(outcome, replay, status), null, null);
        }
    }
}
