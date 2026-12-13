package com.jclinical.payments.domain.webhook;

import com.jclinical.payments.domain.agenda.HoldReadPort;
import com.jclinical.payments.domain.conflict.ConcurrentIntentChangeException;
import com.jclinical.payments.domain.conflict.ConflictResult;
import com.jclinical.payments.domain.conflict.HardConflictService;
import com.jclinical.payments.domain.conflict.IntentNotFoundException;
import com.jclinical.payments.domain.conflict.PaymentObservation;
import com.jclinical.payments.domain.events.DeterministicIds;
import com.jclinical.payments.domain.events.PaymentEventsPort;
import com.jclinical.payments.domain.events.SuspendedPayment;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort.FraudAssessmentRequested;
import com.jclinical.payments.domain.fraud.PostWebhookContext;
import com.jclinical.payments.domain.fraud.PostWebhookContextPort;
import com.jclinical.payments.domain.intent.IntentSettlementPort;
import com.jclinical.payments.domain.intent.IntentSnapshot;
import com.jclinical.payments.domain.intent.PaymentIntentPort;
import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import com.jclinical.payments.domain.intent.PaymentIntentTransitions;
import com.jclinical.payments.domain.intent.ReviewTrigger;
import com.jclinical.payments.domain.ledger.LedgerSource;
import com.jclinical.payments.domain.tx.Atomic;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static com.jclinical.payments.domain.intent.PaymentIntentStatus.ASSESSING;
import static com.jclinical.payments.domain.intent.PaymentIntentStatus.EXPIRED;
import static com.jclinical.payments.domain.intent.PaymentIntentStatus.ISSUING;
import static com.jclinical.payments.domain.intent.PaymentIntentStatus.RISK_PENDING;

/**
 * B8 (CLINYA-67, D-5): procesa la bandeja del webhook de Pey. Por cada fila {@code RECEIVED} de un pago liquidado,
 * <b>en una sola transacción</b> ({@link Atomic}):
 * <ol>
 *   <li>vincula la fila con su intent: por {@code chargeId} ({@code pey_charge_id}); si no hay, por el
 *       {@code intentId} que Payments mandó como metadato al emitir (un intent en {@code UNKNOWN} no guardó el
 *       cobro) y entonces enlaza también el {@code chargeId}. Si el aviso especifica una clínica, debe coincidir
 *       con la del intent antes de enlazar o registrar el pago;</li>
 *   <li>registra el pago con {@link HardConflictService} (ledger + casos; B14);</li>
 *   <li>si el pago es el primario, puntual y exacto, hace el compare-and-set a {@code RISK_PENDING} y encola
 *       {@code fraud.assessment.requested}; si no, lo deja a B14/B11 (caso de revisión) y, si el intent pasó a
 *       {@code REVIEW_REQUIRED}, encola {@code payment.codi.suspended};</li>
 *   <li>marca la fila {@code PROCESSED} con el vínculo.</li>
 * </ol>
 * Si cualquier paso lanza, la transacción se revierte completa (fila, intent, ledger, casos y outbox) y después se
 * cuenta el intento en la fila (otra transacción). Nunca se confirma un pago aquí: {@code PAID} lo decide B9 con el
 * resultado del antifraude.
 *
 * <p><b>Reglas:</b> monto o {@code paidAt} desconocidos ⇒ {@code REVIEW_REQUIRED} (jamás {@code PAID}) y no se
 * inventa una fila del ledger; un webhook cuyo intent aún está en {@code ASSESSING}/{@code ISSUING} se deja
 * {@code RECEIVED} sin contar intento (F-04); uno sin intent se reintenta hasta {@code maxAttempts} y queda
 * {@code FAILED}. Idempotente: una fila {@code PROCESSED} no se toma otra vez y el ledger deduplica por
 * {@code transaction_id}. Montos en centavos, instantes UTC; sin datos personales en logs ni errores.
 */
public class WebhookProcessingService {

    private static final System.Logger LOG = System.getLogger(WebhookProcessingService.class.getName());

    /** Resultado de procesar una fila. */
    public enum Step { IDLE, ADVANCED, RECORDED, REVIEW, DEFERRED, NO_INTENT, FAILED }

    /** Resultado de un paso: qué fila y qué pasó con ella. */
    public record StepResult(String webhookId, Step step) {
    }

    private final WebhookDispatchPort inbox;
    private final IntentLinkPort links;
    private final PaymentIntentPort intents;
    private final HardConflictService conflicts;
    private final IntentSettlementPort settlement;
    private final PostWebhookContextPort context;
    private final HoldReadPort holds;
    private final PaymentEventsPort events;
    private final Atomic atomic;
    private final Clock clock;
    private final int maxAttempts;

    public WebhookProcessingService(WebhookDispatchPort inbox, IntentLinkPort links, PaymentIntentPort intents,
                                    HardConflictService conflicts, IntentSettlementPort settlement,
                                    PostWebhookContextPort context, HoldReadPort holds, PaymentEventsPort events,
                                    Atomic atomic, Clock clock, int maxAttempts) {
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts debe ser >= 1");
        }
        this.inbox = Objects.requireNonNull(inbox, "inbox");
        this.links = Objects.requireNonNull(links, "links");
        this.intents = Objects.requireNonNull(intents, "intents");
        this.conflicts = Objects.requireNonNull(conflicts, "conflicts");
        this.settlement = Objects.requireNonNull(settlement, "settlement");
        this.context = Objects.requireNonNull(context, "context");
        this.holds = Objects.requireNonNull(holds, "holds");
        this.events = Objects.requireNonNull(events, "events");
        this.atomic = Objects.requireNonNull(atomic, "atomic");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.maxAttempts = maxAttempts;
    }

    /**
     * Procesa hasta {@code maxRows} filas, una transacción por fila. Una fila que no avanza (espera, sin intent,
     * fallo) no se vuelve a tomar en la misma pasada, para que no frene a las demás.
     */
    public DispatchReport processPending(int maxRows) {
        Set<String> skip = new HashSet<>();
        int[] counts = new int[Step.values().length];
        int processed = 0;
        for (int i = 0; i < maxRows; i++) {
            StepResult result = processNext(skip);
            if (result.step() == Step.IDLE) {
                break;
            }
            processed++;
            counts[result.step().ordinal()]++;
            if (result.step() != Step.ADVANCED && result.step() != Step.RECORDED && result.step() != Step.REVIEW) {
                skip.add(result.webhookId());
            }
        }
        return new DispatchReport(processed, counts[Step.ADVANCED.ordinal()], counts[Step.RECORDED.ordinal()],
                counts[Step.REVIEW.ordinal()], counts[Step.DEFERRED.ordinal()], counts[Step.NO_INTENT.ordinal()],
                counts[Step.FAILED.ordinal()]);
    }

    /**
     * Toma y procesa una fila en una transacción. Si lanza, revierte todo y cuenta el intento en la fila.
     *
     * @param skip filas que no deben tomarse (ya intentadas en esta pasada)
     */
    public StepResult processNext(Set<String> skip) {
        String[] current = new String[1];
        try {
            return atomic.run(() -> processClaimed(skip, current));
        } catch (RuntimeException failure) {
            if (current[0] == null) {
                throw failure;
            }
            String webhookId = current[0];
            String code = failure.getClass().getSimpleName();
            atomic.run(() -> {
                inbox.recordFailure(webhookId, code, false, maxAttempts);
                return null;
            });
            return new StepResult(webhookId, Step.FAILED);
        }
    }

    private StepResult processClaimed(Set<String> skip, String[] current) {
        Optional<PendingWebhook> claimed = inbox.claimNext(skip);
        if (claimed.isEmpty()) {
            return new StepResult(null, Step.IDLE);
        }
        PendingWebhook row = claimed.get();
        current[0] = row.webhookId();

        Optional<UUID> byCharge = row.chargeId() == null ? Optional.empty() : links.findIdByChargeId(row.chargeId());
        boolean byReference = false;
        UUID intentId;
        if (byCharge.isPresent()) {
            intentId = byCharge.get();
        } else if (row.intentRef() != null && links.exists(row.intentRef())) {
            intentId = row.intentRef();
            byReference = true;
        } else {
            inbox.recordFailure(row.webhookId(), "NO_INTENT", false, maxAttempts);
            return new StepResult(row.webhookId(), Step.NO_INTENT);
        }

        IntentSnapshot intent = intents.lockAndFind(intentId).orElseThrow(() -> new IntentNotFoundException(intentId));
        if (row.clinicId() != null && !row.clinicId().equals(intent.clinicId())) {
            LOG.log(System.Logger.Level.WARNING, "Se rechazó un webhook de Pey por CLINIC_MISMATCH");
            return permanent(row, "CLINIC_MISMATCH");
        }
        if (row.intentRef() != null && !row.intentRef().equals(intentId)) {
            return permanent(row, "INTENT_REF_MISMATCH");
        }
        if (intent.status() == ASSESSING || intent.status() == ISSUING) {
            return new StepResult(row.webhookId(), Step.DEFERRED);
        }
        if (byReference) {
            if (row.chargeId() == null) {
                return permanent(row, "CHARGE_UNKNOWN");
            }
            if (intent.chargeId() != null && !intent.chargeId().equals(row.chargeId())) {
                return permanent(row, "CHARGE_MISMATCH");
            }
            if (intent.chargeId() == null) {
                if (!links.bindChargeId(intentId, row.chargeId())) {
                    throw new IllegalStateException("No se pudo enlazar el cobro al intent " + intentId);
                }
                intent = intents.lockAndFind(intentId).orElseThrow(() -> new IntentNotFoundException(intentId));
            }
        }

        String missing = unrecordableReason(row);
        if (missing != null) {
            return unrecordable(row, intent, missing);
        }

        ConflictResult result = conflicts.record(new PaymentObservation(intent.id(), row.transactionId(),
                row.chargeId(), row.paidAmountCents(), row.currency(), row.paidAt(), LedgerSource.WEBHOOK));
        if (result.eligibleForRiskAssessment()) {
            advance(row, intent);
            inbox.markProcessed(row.webhookId(), intent.id(), clock.instant());
            return new StepResult(row.webhookId(), Step.ADVANCED);
        }
        if (result.movedToReview()) {
            String reason = result.caseType() == null ? "REVIEW" : result.caseType().name();
            events.enqueueSuspended(new SuspendedPayment(intent.id(), intent.clinicId(), intent.appointmentRequestId(),
                    intent.attemptNumber(), reason));
        }
        inbox.markProcessed(row.webhookId(), intent.id(), clock.instant());
        return new StepResult(row.webhookId(), result.movedToReview() ? Step.REVIEW : Step.RECORDED);
    }

    /** Falta un dato firmado sin el cual el pago no se puede registrar: nunca se inventa. */
    private static String unrecordableReason(PendingWebhook row) {
        if (row.paidAmountCents() == null) {
            return "AMOUNT_UNKNOWN";
        }
        if (row.paidAt() == null) {
            return "PAID_AT_UNKNOWN";
        }
        if (row.currency() == null) {
            return "CURRENCY_UNKNOWN";
        }
        return null;
    }

    /**
     * Monto, fecha o moneda desconocidos: el intent pasa a {@code REVIEW_REQUIRED} (si §4 lo permite) y la fila
     * queda vinculada; B11 le abre su caso formal (F-06). Si el intent no puede pasar a revisión, la fila queda
     * {@code FAILED} para atención manual, porque el dinero no se puede registrar.
     */
    private StepResult unrecordable(PendingWebhook row, IntentSnapshot intent, String reason) {
        if (!PaymentIntentTransitions.isReviewAllowed(intent.status(), ReviewTrigger.AMOUNT_MISMATCH)) {
            return permanent(row, reason);
        }
        if (!settlement.markReviewRequired(intent.id(), intent.status(), reason, null)) {
            IntentSnapshot actual = intents.lockAndFind(intent.id()).orElse(null);
            throw new ConcurrentIntentChangeException(intent.id(), intent.status(),
                    actual == null ? null : actual.status());
        }
        events.enqueueSuspended(new SuspendedPayment(intent.id(), intent.clinicId(), intent.appointmentRequestId(),
                intent.attemptNumber(), reason));
        inbox.markProcessed(row.webhookId(), intent.id(), clock.instant());
        return new StepResult(row.webhookId(), Step.REVIEW);
    }

    private StepResult permanent(PendingWebhook row, String code) {
        inbox.recordFailure(row.webhookId(), code, true, maxAttempts);
        return new StepResult(row.webhookId(), Step.FAILED);
    }

    /** CAS a {@code RISK_PENDING} y evaluación POST_WEBHOOK en el outbox; todo en la transacción del llamador. */
    private void advance(PendingWebhook row, IntentSnapshot intent) {
        PaymentIntentStatus from = intent.status();
        PaymentIntentTransitions.requireAllowed(from, RISK_PENDING);
        if (!intents.compareAndSetStatus(intent.id(), from, RISK_PENDING)) {
            PaymentIntentStatus actual = intents.lockAndFind(intent.id()).map(IntentSnapshot::status).orElse(null);
            throw new ConcurrentIntentChangeException(intent.id(), from, actual);
        }
        Instant now = clock.instant();
        PostWebhookContext ctx = context.load(intent.id(), row.webhookId(), now);
        boolean holdStillValid = intent.holdId() != null && !holds.find(intent.holdId()).isLostAt(now);
        // UNKNOWN no existe en el contrato antifraude v1.0: el cobro existe, se informa como ISSUED. Sin
        // expires_at (intent que nunca guardó la respuesta de emisión) se usa paidAt: no se inventa un vencimiento.
        FraudAssessmentPort.IntentStatus statusAtWebhook = from == EXPIRED
                ? FraudAssessmentPort.IntentStatus.EXPIRED : FraudAssessmentPort.IntentStatus.ISSUED;
        Instant expiresAt = intent.expiresAt() != null ? intent.expiresAt() : row.paidAt();
        events.enqueueFraudAssessmentRequested(new FraudAssessmentRequested("1.0",
                DeterministicIds.requestedEventId(intent.id(), row.transactionId()), utc(now), "POST_WEBHOOK",
                intent.clinicId(), intent.id(), row.transactionId(), row.webhookId(), ctx.channel(),
                intent.amountCents(), row.paidAmountCents(), row.currency(), statusAtWebhook, utc(expiresAt),
                utc(row.paidAt()), holdStillValid, ctx.patientHmac(), ctx.signals()));
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
