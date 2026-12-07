package com.jclinical.billing.domain.stripe;

import com.jclinical.billing.domain.model.AssignPlanCommand;
import com.jclinical.billing.domain.ports.out.BillingOutboxPort;
import com.jclinical.billing.domain.ports.out.TransactionRunnerPort;
import com.jclinical.core.events.BillingInvoicePaidEvent;
import com.jclinical.core.events.BillingPaymentFailedEvent;
import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.core.plan.ClinicPlanCode;
import com.jclinical.core.plan.PlanSnapshot;
import com.jclinical.core.plan.PlanStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Reglas de negocio de los eventos de Stripe. El plan solo sube con una factura pagada
 * ({@code invoice.paid}); el redirect de Checkout y los eventos de suscripción únicamente
 * enlazan la suscripción con la clínica y jamás conceden acceso.
 */
public class StripeBillingService {

    public static final Duration GRACE_PERIOD = Duration.ofDays(7);

    private final PlanAssignmentPort plans;
    private final SubscriptionRepositoryPort subscriptions;
    private final AppliedInvoicePort appliedInvoices;
    private final BillingOutboxPort outbox;
    private final TransactionRunnerPort transactions;

    public StripeBillingService(
            PlanAssignmentPort plans,
            SubscriptionRepositoryPort subscriptions,
            AppliedInvoicePort appliedInvoices,
            BillingOutboxPort outbox,
            TransactionRunnerPort transactions) {
        this.plans = plans;
        this.subscriptions = subscriptions;
        this.appliedInvoices = appliedInvoices;
        this.outbox = outbox;
        this.transactions = transactions;
    }

    /**
     * Procesa un evento de facturación ya verificado y no repetido. Solo {@code invoice.paid} concede el plan;
     * el pago fallido abre la gracia de {@link #GRACE_PERIOD}, la cancelación deja el plan vencido y los demás
     * eventos únicamente enlazan la suscripción con su clínica.
     *
     * @param event evento normalizado de Stripe
     * @return qué se hizo con el evento (aplicado, enlazado, factura repetida, obsoleto o ignorado)
     */
    public HandleOutcome handle(BillingEvent event) {
        return switch (event.type()) {
            case CHECKOUT_COMPLETED, SUBSCRIPTION_UPDATED -> link(event);
            case INVOICE_PAID -> invoicePaid(event);
            case INVOICE_PAYMENT_FAILED -> paymentFailed(event);
            case SUBSCRIPTION_DELETED -> subscriptionDeleted(event);
        };
    }

    private HandleOutcome link(BillingEvent event) {
        Optional<SubscriptionRecord> existing = findRecord(event);
        UUID clinicId = event.clinicId() != null ? event.clinicId() : existing.map(SubscriptionRecord::clinicId).orElse(null);
        if (event.subscriptionId() == null || clinicId == null) {
            return HandleOutcome.IGNORED;
        }
        ClinicPlanCode planCode = event.planCode() != null ? event.planCode() : existing.map(SubscriptionRecord::planCode).orElse(null);
        subscriptions.save(new SubscriptionRecord(
                event.subscriptionId(),
                clinicId,
                event.customerId() != null ? event.customerId() : existing.map(SubscriptionRecord::customerId).orElse(null),
                planCode,
                event.planCode() != null ? event.extraUsers() : existing.map(SubscriptionRecord::extraUsers).orElse(0),
                event.planCode() != null ? event.extraStorageBytes() : existing.map(SubscriptionRecord::extraStorageBytes).orElse(0L),
                existing.map(SubscriptionRecord::lastStateEventAt).orElse(null),
                existing.map(SubscriptionRecord::graceUntil).orElse(null)));
        return HandleOutcome.LINKED;
    }

    private HandleOutcome invoicePaid(BillingEvent event) {
        Optional<SubscriptionRecord> existing = findRecord(event);
        UUID clinicId = event.clinicId() != null ? event.clinicId() : existing.map(SubscriptionRecord::clinicId).orElse(null);
        ClinicPlanCode planCode = event.planCode() != null ? event.planCode() : existing.map(SubscriptionRecord::planCode).orElse(null);
        if (clinicId == null || planCode == null) {
            return HandleOutcome.IGNORED;
        }
        if (isStale(existing, event)) {
            return HandleOutcome.STALE;
        }
        if (event.invoiceId() != null && !appliedInvoices.markApplied(event.invoiceId())) {
            return HandleOutcome.DUPLICATE_INVOICE;
        }
        int extraUsers = event.planCode() != null ? event.extraUsers() : existing.map(SubscriptionRecord::extraUsers).orElse(0);
        long extraStorage = event.planCode() != null ? event.extraStorageBytes() : existing.map(SubscriptionRecord::extraStorageBytes).orElse(0L);
        plans.assign(new AssignPlanCommand(clinicId, planCode, PlanStatus.ACTIVE, extraUsers, extraStorage, null,
                "Stripe invoice.paid " + event.invoiceId()));
        saveState(event, clinicId, planCode, extraUsers, extraStorage, null);
        outbox.enqueue(DomainEventRoutingKeys.BILLING_INVOICE_PAID, new BillingInvoicePaidEvent(
                "stripe-invoice:" + event.invoiceId(), clinicId, event.subscriptionId(), event.invoiceId(),
                planCode.name(), event.amountPaidCents(), event.currency(), event.createdAt()));
        return HandleOutcome.APPLIED;
    }

    private HandleOutcome paymentFailed(BillingEvent event) {
        Optional<SubscriptionRecord> existing = findRecord(event);
        UUID clinicId = resolveClinic(event, existing);
        if (clinicId == null || isStale(existing, event)) {
            return clinicId == null ? HandleOutcome.IGNORED : HandleOutcome.STALE;
        }
        Optional<PlanSnapshot> current = plans.currentPlan(clinicId);
        // Solo un plan activo pasa a gracia: uno vencido no se reabre por un evento tardío.
        if (current.isEmpty() || current.get().status() == PlanStatus.LAPSED) {
            return HandleOutcome.IGNORED;
        }
        PlanSnapshot plan = current.get();
        plans.assign(new AssignPlanCommand(clinicId, plan.planCode(), PlanStatus.GRACE, plan.extraUsers(),
                plan.extraStorageBytes(), null, "Stripe invoice.payment_failed"));
        Instant graceUntil = event.createdAt().plus(GRACE_PERIOD);
        saveState(event, clinicId, plan.planCode(), plan.extraUsers(), plan.extraStorageBytes(), graceUntil);
        outbox.enqueue(DomainEventRoutingKeys.BILLING_PAYMENT_FAILED, new BillingPaymentFailedEvent(
                "stripe-event:" + event.eventId(), clinicId, event.subscriptionId(), event.invoiceId(),
                plan.planCode().name(), graceUntil, event.createdAt()));
        return HandleOutcome.APPLIED;
    }

    private HandleOutcome subscriptionDeleted(BillingEvent event) {
        Optional<SubscriptionRecord> existing = findRecord(event);
        UUID clinicId = resolveClinic(event, existing);
        if (clinicId == null || isStale(existing, event)) {
            return clinicId == null ? HandleOutcome.IGNORED : HandleOutcome.STALE;
        }
        Optional<PlanSnapshot> current = plans.currentPlan(clinicId);
        if (current.isEmpty()) {
            return HandleOutcome.IGNORED;
        }
        PlanSnapshot plan = current.get();
        plans.assign(new AssignPlanCommand(clinicId, plan.planCode(), PlanStatus.LAPSED, plan.extraUsers(),
                plan.extraStorageBytes(), null, "Stripe customer.subscription.deleted"));
        saveState(event, clinicId, plan.planCode(), plan.extraUsers(), plan.extraStorageBytes(), null);
        return HandleOutcome.APPLIED;
    }

    /**
     * Pasa a LAPSED los planes cuya gracia de {@link #GRACE_PERIOD} ya terminó. Un plan que ya no está
     * en GRACE (pagó o ya venció) conserva su estado y solo se limpia el plazo. Un fallo en una
     * suscripción se cuenta y no detiene a las demás.
     */
    public GraceExpiryResult expireGrace(Instant now) {
        int expired = 0;
        int failed = 0;
        for (SubscriptionRecord record : subscriptions.findGraceExpiredBy(now)) {
            try {
                if (transactions.inTransaction(() -> lapseIfStillInGrace(record))) {
                    expired++;
                }
            } catch (RuntimeException e) {
                failed++;
            }
        }
        return new GraceExpiryResult(expired, failed);
    }

    private boolean lapseIfStillInGrace(SubscriptionRecord record) {
        Optional<PlanSnapshot> current = plans.currentPlan(record.clinicId());
        boolean inGrace = current.isPresent() && current.get().status() == PlanStatus.GRACE;
        if (inGrace) {
            PlanSnapshot plan = current.get();
            plans.assign(new AssignPlanCommand(record.clinicId(), plan.planCode(), PlanStatus.LAPSED,
                    plan.extraUsers(), plan.extraStorageBytes(), null, "Gracia de pago vencida"));
        }
        subscriptions.save(new SubscriptionRecord(record.subscriptionId(), record.clinicId(), record.customerId(),
                record.planCode(), record.extraUsers(), record.extraStorageBytes(), record.lastStateEventAt(), null));
        return inGrace;
    }

    private Optional<SubscriptionRecord> findRecord(BillingEvent event) {
        Optional<SubscriptionRecord> bySubscription = event.subscriptionId() == null
                ? Optional.empty()
                : subscriptions.findBySubscriptionId(event.subscriptionId());
        if (bySubscription.isPresent() || event.clinicId() == null) {
            return bySubscription;
        }
        return subscriptions.findByClinicId(event.clinicId());
    }

    private static UUID resolveClinic(BillingEvent event, Optional<SubscriptionRecord> existing) {
        return event.clinicId() != null ? event.clinicId() : existing.map(SubscriptionRecord::clinicId).orElse(null);
    }

    private static boolean isStale(Optional<SubscriptionRecord> existing, BillingEvent event) {
        return existing.map(SubscriptionRecord::lastStateEventAt)
                .filter(last -> event.createdAt().isBefore(last))
                .isPresent();
    }

    private void saveState(BillingEvent event, UUID clinicId, ClinicPlanCode planCode, int extraUsers,
                           long extraStorage, Instant graceUntil) {
        if (event.subscriptionId() == null) {
            return;
        }
        String customerId = event.customerId() != null
                ? event.customerId()
                : subscriptions.findBySubscriptionId(event.subscriptionId()).map(SubscriptionRecord::customerId).orElse(null);
        subscriptions.save(new SubscriptionRecord(event.subscriptionId(), clinicId, customerId, planCode,
                extraUsers, extraStorage, event.createdAt(), graceUntil));
    }
}
