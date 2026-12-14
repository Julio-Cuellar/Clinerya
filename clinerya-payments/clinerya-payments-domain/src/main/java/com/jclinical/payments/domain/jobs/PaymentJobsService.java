package com.jclinical.payments.domain.jobs;

import com.jclinical.payments.domain.account.PeyAccountNotConfiguredException;
import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import com.jclinical.payments.domain.intent.PaymentIntentTransitions;
import com.jclinical.payments.domain.pey.PeyChargeLookupResult;
import com.jclinical.payments.domain.pey.PeyClient;
import com.jclinical.payments.domain.pey.PeyClientProvider;
import com.jclinical.payments.domain.pey.PeyPayment;
import com.jclinical.payments.domain.tx.Atomic;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.IntSupplier;

import static com.jclinical.payments.domain.intent.PaymentIntentStatus.ASSESSING;
import static com.jclinical.payments.domain.intent.PaymentIntentStatus.CANCELLED;
import static com.jclinical.payments.domain.intent.PaymentIntentStatus.CLOSED;
import static com.jclinical.payments.domain.intent.PaymentIntentStatus.EXPIRED;
import static com.jclinical.payments.domain.intent.PaymentIntentStatus.ISSUE_FAILED;
import static com.jclinical.payments.domain.intent.PaymentIntentStatus.ISSUED;
import static com.jclinical.payments.domain.intent.PaymentIntentStatus.ISSUING;
import static com.jclinical.payments.domain.intent.PaymentIntentStatus.REVIEW_REQUIRED;
import static com.jclinical.payments.domain.intent.PaymentIntentStatus.RISK_PENDING;
import static com.jclinical.payments.domain.intent.PaymentIntentStatus.UNKNOWN;

/**
 * B12 (CLINYA-78): jobs de expiracion y conciliacion de los intents de Payments (plan CLINYA-2 v4.19, §4, R-04b,
 * R-04c, E3, D-7, I12). Cada etapa es independiente e idempotente y se puede ejecutar a la vez en varias instancias:
 * se leen candidatos sin bloqueo y cada transicion es un compare-and-set por fila ({@link PaymentJobsStore#transition})
 * en una transaccion corta junto con su evento; solo quien gana el CAS produce efectos (I3). Las llamadas a Pey
 * ({@link PeyClient#getCharge}) se hacen <b>fuera</b> de toda transaccion (§6.1).
 *
 * <ul>
 *   <li>{@link #failOrphanAssessing}: {@code ASSESSING} huerfano ({@code > N}) → {@code ISSUE_FAILED} + {@code failed}.
 *       Es seguro: en {@code ASSESSING} nunca se llamo a Agenda ni a Pey. La alternativa del plan (reevaluar PRE_QR)
 *       exige el {@code validUntil} del comando, que no se persiste, asi que se cierra y Automation reintenta (A6).</li>
 *   <li>{@link #markOrphanIssuingUnknown}: {@code ISSUING} huerfano → {@code UNKNOWN} + {@code suspended}. Jamas se
 *       reemite: pudo haberse creado el cobro.</li>
 *   <li>{@link #timeoutRiskPending}: {@code RISK_PENDING} sin {@code completed} → {@code REVIEW_REQUIRED}
 *       ({@code FRAUD_TIMEOUT}). No se pide un {@code requested} nuevo: el pago ya esta registrado y la revision
 *       manual (override D5) es la salida; un {@code completed} tardio queda registrado sin efectos (B9).</li>
 *   <li>{@link #expireIssued}: {@code ISSUED → EXPIRED} solo si {@code now > expires_at + gracia}, no hay fila de la
 *       bandeja sin resolver y {@code getCharge} confirma que no hay pagos. Un pago que el webhook no trajo entra a la
 *       bandeja y lo registra B8/B14; {@code Inconclusive} no cierra.</li>
 *   <li>{@link #closeExpired}: {@code EXPIRED/CANCELLED → CLOSED} (libera el indice de intent vivo) con la misma prueba
 *       y {@code failed} para que Automation libere el hold.</li>
 *   <li>{@link #reconcileUnknown}: {@code UNKNOWN} sin webhook pasado el plazo → {@code REVIEW_REQUIRED}
 *       ({@code UNKNOWN_UNRESOLVED}); nunca {@code EXPIRED} ni reemision. Si B6 alcanzo a guardar el {@code chargeId},
 *       antes se consulta a Pey.</li>
 *   <li>{@link #openFormalCases}: B11 da su caso a los intents en {@code REVIEW_REQUIRED} sin uno (F-06).</li>
 * </ul>
 *
 * <p><b>Tiempo:</b> reloj inyectado, instantes UTC; todas las comparaciones son estrictas. <b>Privacidad:</b> ni
 * logs ni metricas ni errores llevan el paciente ni el {@code chargeId}.
 */
public class PaymentJobsService {

    private static final System.Logger LOG = System.getLogger(PaymentJobsService.class.getName());

    private final PaymentJobsStore store;
    private final PeyClientProvider peyClients;
    private final PaymentJobEvents events;
    private final FormalCases formalCases;
    private final PaymentJobsMonitor monitor;
    private final Atomic atomic;
    private final JobsSettings settings;
    private final Clock clock;

    public PaymentJobsService(PaymentJobsStore store, PeyClientProvider peyClients, PaymentJobEvents events,
                              FormalCases formalCases, PaymentJobsMonitor monitor, Atomic atomic,
                              JobsSettings settings, Clock clock) {
        this.store = Objects.requireNonNull(store, "store");
        this.peyClients = Objects.requireNonNull(peyClients, "peyClients");
        this.events = Objects.requireNonNull(events, "events");
        this.formalCases = Objects.requireNonNull(formalCases, "formalCases");
        this.monitor = Objects.requireNonNull(monitor, "monitor");
        this.atomic = Objects.requireNonNull(atomic, "atomic");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Ejecuta todas las etapas en orden. Una etapa que falla (error tecnico) se cuenta, se registra sin datos del pago
     * y no frena a las demas; nunca lanza.
     */
    public JobsReport runAll() {
        int[] failed = {0};
        int assessing = stage(failed, this::failOrphanAssessing);
        int issuing = stage(failed, this::markOrphanIssuingUnknown);
        int fraud = stage(failed, this::timeoutRiskPending);
        int expired = stage(failed, this::expireIssued);
        int closed = stage(failed, this::closeExpired);
        int unknown = stage(failed, this::reconcileUnknown);
        int cases = stage(failed, this::openFormalCases);
        stage(failed, () -> {
            publishSnapshot();
            return 0;
        });
        return new JobsReport(assessing, issuing, fraud, expired, closed, unknown, cases, failed[0]);
    }

    private int stage(int[] failed, IntSupplier work) {
        try {
            return work.getAsInt();
        } catch (RuntimeException failure) {
            failed[0]++;
            monitor.count(JobMetric.STAGE_FAILED, 1);
            LOG.log(System.Logger.Level.WARNING, "Una etapa de los jobs de pagos fallo: {0}",
                    failure.getClass().getSimpleName());
            return 0;
        }
    }

    // ------------------------------------------------------------------------------------------ (a) huerfanos

    /** {@code ASSESSING} huerfano → {@code ISSUE_FAILED(ASSESSING_ORPHANED)} + {@code failed}. */
    public int failOrphanAssessing() {
        int moved = 0;
        Instant now = clock.instant();
        Duration orphanAfter = settings.orphanAfter();
        for (JobIntent intent : stale(ASSESSING, orphanAfter)) {
            if (closeOrphan(intent, ISSUE_FAILED, JobReasons.ASSESSING_ORPHANED, now.minus(orphanAfter), now,
                    events::failed)) {
                moved++;
                monitor.count(JobMetric.ASSESSING_FAILED, 1);
            }
        }
        return moved;
    }

    /** {@code ISSUING} huerfano → {@code UNKNOWN(ISSUING_ORPHANED)} + {@code suspended}; nunca se reemite. */
    public int markOrphanIssuingUnknown() {
        int moved = 0;
        Instant now = clock.instant();
        Duration orphanAfter = settings.orphanAfter();
        for (JobIntent intent : stale(ISSUING, orphanAfter)) {
            if (closeOrphan(intent, UNKNOWN, JobReasons.ISSUING_ORPHANED, now.minus(orphanAfter), now,
                    events::suspended)) {
                moved++;
                monitor.count(JobMetric.ISSUING_TO_UNKNOWN, 1);
            }
        }
        return moved;
    }

    // ------------------------------------------------------------------------------------------ (b) antifraude

    /** {@code RISK_PENDING} sin {@code completed} en {@code X} → {@code REVIEW_REQUIRED(FRAUD_TIMEOUT)} (R-04c). */
    public int timeoutRiskPending() {
        int moved = 0;
        for (JobIntent intent : stale(RISK_PENDING, settings.fraudTimeoutAfter())) {
            if (move(intent, REVIEW_REQUIRED, JobReasons.FRAUD_TIMEOUT, events::suspended)) {
                moved++;
                monitor.count(JobMetric.FRAUD_TIMEOUT, 1);
            }
        }
        return moved;
    }

    // ------------------------------------------------------------------------------------------ (c) expiracion

    /** {@code ISSUED → EXPIRED} bajo las condiciones de §4 (ver la documentacion de la clase). */
    public int expireIssued() {
        Instant now = clock.instant();
        int expired = 0;
        int lookups = 0;
        List<JobIntent> due = store.findIssuedExpiredBefore(now.minus(settings.expiryGrace()), settings.batchSize());
        for (JobIntent intent : due) {
            if (intent.expiresAt() == null || !now.isAfter(intent.expiresAt().plus(settings.expiryGrace()))) {
                continue;
            }
            if (intent.chargeId() == null) {
                sendToReview(intent, JobReasons.CHARGE_MISSING);
                continue;
            }
            if (store.hasUnresolvedInbox(intent.id(), intent.chargeId())) {
                monitor.count(JobMetric.EXPIRY_BLOCKED, 1);
                continue;
            }
            if (lookups >= settings.lookupBatchSize()) {
                break;
            }
            lookups++;
            switch (lookup(intent)) {
                case NO_PAYMENT -> {
                    if (move(intent, EXPIRED, JobReasons.INTENT_EXPIRED, events::suspended, true)) {
                        expired++;
                        monitor.count(JobMetric.ISSUED_EXPIRED, 1);
                    }
                }
                case NOT_FOUND -> sendToReview(intent, JobReasons.PEY_CHARGE_NOT_FOUND);
                case INCONCLUSIVE, CREDENTIALS_MISSING -> monitor.count(JobMetric.EXPIRY_DEFERRED, 1);
                case PAYMENT_RECORDED -> { }
            }
        }
        return expired;
    }

    /**
     * {@code EXPIRED/CANCELLED → CLOSED} cuando {@code getCharge} prueba que no hubo pago y el cobro ya no admite
     * pago ({@code now > expires_at + gracia}); {@code failed} libera el hold en Automation. Una consulta inconclusa
     * tras {@code closeGiveUpAfter} lleva a revisión manual. Si faltan credenciales se difiere el intento.
     */
    public int closeExpired() {
        Instant now = clock.instant();
        int closed = 0;
        int lookups = 0;
        for (PaymentIntentStatus status : new PaymentIntentStatus[]{EXPIRED, CANCELLED}) {
            for (JobIntent intent : stale(status, settings.closeAfter())) {
                if (intent.expiresAt() == null || !now.isAfter(intent.expiresAt().plus(settings.expiryGrace()))) {
                    continue;
                }
                if (intent.chargeId() == null) {
                    sendToReview(intent, JobReasons.CHARGE_MISSING);
                    continue;
                }
                if (store.hasUnresolvedInbox(intent.id(), intent.chargeId())) {
                    monitor.count(JobMetric.EXPIRY_BLOCKED, 1);
                    continue;
                }
                if (lookups >= settings.lookupBatchSize()) {
                    return closed;
                }
                lookups++;
                switch (lookup(intent)) {
                    case NO_PAYMENT -> {
                        String reason = status == EXPIRED ? JobReasons.PAYMENT_EXPIRED
                                : JobReasons.CHARGE_CANCELLED_UNPAID;
                        if (move(intent, CLOSED, reason, events::failed, true)) {
                            closed++;
                            monitor.count(JobMetric.CLOSED, 1);
                        }
                    }
                    case NOT_FOUND -> sendToReview(intent, JobReasons.PEY_CHARGE_NOT_FOUND);
                    case INCONCLUSIVE -> {
                        if (olderThan(intent, settings.closeGiveUpAfter(), now)) {
                            sendToReview(intent, JobReasons.CLOSE_INCONCLUSIVE);
                        } else {
                            monitor.count(JobMetric.EXPIRY_DEFERRED, 1);
                        }
                    }
                    case CREDENTIALS_MISSING -> monitor.count(JobMetric.EXPIRY_DEFERRED, 1);
                    case PAYMENT_RECORDED -> { }
                }
            }
        }
        return closed;
    }

    // ------------------------------------------------------------------------------------------ (d) UNKNOWN

    /**
     * {@code UNKNOWN} sin webhook pasado el plazo → {@code REVIEW_REQUIRED(UNKNOWN_UNRESOLVED)}.
     * Con {@code chargeId} y sin credenciales, se difiere hasta poder consultar.
     */
    public int reconcileUnknown() {
        int moved = 0;
        int lookups = 0;
        for (JobIntent intent : stale(UNKNOWN, settings.unknownReviewAfter())) {
            if (store.hasUnresolvedInbox(intent.id(), intent.chargeId())) {
                monitor.count(JobMetric.EXPIRY_BLOCKED, 1);
                continue;
            }
            if (intent.chargeId() != null) {
                // B6 alcanzo a guardar el cobro: Pey si puede consultarse; un pago entra por la bandeja (B8).
                if (lookups >= settings.lookupBatchSize()) {
                    continue;
                }
                lookups++;
                Lookup result = lookup(intent);
                if (result == Lookup.PAYMENT_RECORDED || result == Lookup.CREDENTIALS_MISSING) {
                    continue;
                }
            }
            if (move(intent, REVIEW_REQUIRED, JobReasons.UNKNOWN_UNRESOLVED, events::suspended)) {
                moved++;
                monitor.count(JobMetric.UNKNOWN_TO_REVIEW, 1);
            }
        }
        return moved;
    }

    // ------------------------------------------------------------------------------------------ casos y metricas

    /** B11: casos formales para los intents en {@code REVIEW_REQUIRED} sin caso (F-06). */
    public int openFormalCases() {
        int created = formalCases.openMissing(settings.batchSize());
        if (created > 0) {
            monitor.count(JobMetric.CASES_CREATED, created);
        }
        return created;
    }

    /** Publica intents por estado y antiguedades, y alerta lo que supera su umbral (D-7). */
    public void publishSnapshot() {
        Instant now = clock.instant();
        Map<PaymentIntentStatus, StatusStat> stats = store.statusStats();
        monitor.snapshot(stats, now);
        alertIfStuck(stats, ISSUING, JobAlert.ISSUING_STUCK, settings.orphanAfter(), now);
        alertIfStuck(stats, RISK_PENDING, JobAlert.RISK_PENDING_STUCK, settings.fraudAlertAfter(), now);
        alertIfStuck(stats, UNKNOWN, JobAlert.UNKNOWN_STUCK, settings.unknownAlertAfter(), now);
    }

    private void alertIfStuck(Map<PaymentIntentStatus, StatusStat> stats, PaymentIntentStatus status, JobAlert alert,
                              Duration threshold, Instant now) {
        StatusStat stat = stats.get(status);
        if (stat == null || stat.count() == 0 || stat.oldestUpdatedAt() == null) {
            return;
        }
        Duration age = Duration.between(stat.oldestUpdatedAt(), now);
        if (age.compareTo(threshold) > 0) {
            monitor.alert(alert, stat.count(), age);
        }
    }

    // ------------------------------------------------------------------------------------------ internos

    private enum Lookup { NO_PAYMENT, PAYMENT_RECORDED, NOT_FOUND, INCONCLUSIVE, CREDENTIALS_MISSING }

    /** Candidatos mas viejos que {@code window}; el dominio vuelve a comprobar la edad (estricta). */
    private List<JobIntent> stale(PaymentIntentStatus status, Duration window) {
        Instant now = clock.instant();
        return store.findStale(status, now.minus(window), settings.batchSize()).stream()
                .filter(intent -> olderThan(intent, window, now)).toList();
    }

    private static boolean olderThan(JobIntent intent, Duration window, Instant now) {
        return Duration.between(intent.updatedAt(), now).compareTo(window) > 0;
    }

    /**
     * {@code getCharge} fuera de toda transaccion. {@code Found} con pagos: cada pago que la bandeja no tenga entra como
     * fila {@code RECEIVED} y B8/B14 lo registran por su camino (el intent no se cierra). Una excepcion se trata como
     * {@code Inconclusive}. Sin credenciales de la clínica se difiere el intent hasta poder consultar.
     */
    private Lookup lookup(JobIntent intent) {
        PeyChargeLookupResult result;
        try {
            result = peyClients.forClinic(intent.clinicId()).getCharge(intent.chargeId(), intent.channel());
        } catch (PeyAccountNotConfiguredException missing) {
            LOG.log(System.Logger.Level.WARNING,
                    "Se difiere la consulta a Pey del intent {0} por falta de credenciales de la clínica", intent.id());
            return Lookup.CREDENTIALS_MISSING;
        } catch (RuntimeException failure) {
            LOG.log(System.Logger.Level.WARNING, "getCharge del intent {0} lanzo {1}: no es concluyente", intent.id(),
                    failure.getClass().getSimpleName());
            return Lookup.INCONCLUSIVE;
        }
        if (result instanceof PeyChargeLookupResult.Found found) {
            if (found.payments().isEmpty()) {
                return Lookup.NO_PAYMENT;
            }
            Instant now = clock.instant();
            for (PeyPayment payment : found.payments()) {
                MissedPayment missed = new MissedPayment(intent.id(), intent.chargeId(), payment.transactionId(),
                        payment.amountCents(), payment.paidAt(), settings.eventTypeFor(intent.channel()), now);
                if (store.recordMissedPayment(missed)) {
                    monitor.count(JobMetric.PAYMENTS_RECOVERED, 1);
                }
            }
            return Lookup.PAYMENT_RECORDED;
        }
        if (result instanceof PeyChargeLookupResult.ConclusiveNotFound) {
            return Lookup.NOT_FOUND;
        }
        return Lookup.INCONCLUSIVE;
    }

    private boolean move(JobIntent intent, PaymentIntentStatus next, String reason,
                         BiConsumer<JobIntent, String> event) {
        return move(intent, next, reason, event, false);
    }

    /** Cierra huérfanos con CAS y publica el evento en la misma transacción; el store comprueba lease vigente. */
    private boolean closeOrphan(JobIntent intent, PaymentIntentStatus next, String reason, Instant staleBefore,
                                Instant now, BiConsumer<JobIntent, String> event) {
        PaymentIntentTransitions.requireAllowed(intent.status(), next);
        return atomic.run(() -> {
            if (!store.closeOrphan(intent.id(), intent.status(), next, reason, staleBefore, now)) return false;
            event.accept(intent, reason);
            return true;
        });
    }

    /**
     * CAS y evento en una sola transaccion. Si {@code recheckInbox}, vuelve a mirar la bandeja dentro de la transaccion
     * (un webhook pudo llegar mientras se consultaba a Pey).
     */
    private boolean move(JobIntent intent, PaymentIntentStatus next, String reason,
                         BiConsumer<JobIntent, String> event, boolean recheckInbox) {
        PaymentIntentTransitions.requireAllowed(intent.status(), next);
        return atomic.run(() -> {
            if (recheckInbox && store.hasUnresolvedInbox(intent.id(), intent.chargeId())) {
                monitor.count(JobMetric.EXPIRY_BLOCKED, 1);
                return false;
            }
            if (!store.transition(intent.id(), intent.status(), next, reason)) {
                return false;
            }
            event.accept(intent, reason);
            return true;
        });
    }

    private void sendToReview(JobIntent intent, String reason) {
        if (move(intent, REVIEW_REQUIRED, reason, events::suspended)) {
            monitor.count(JobMetric.SENT_TO_REVIEW, 1);
        }
    }
}
