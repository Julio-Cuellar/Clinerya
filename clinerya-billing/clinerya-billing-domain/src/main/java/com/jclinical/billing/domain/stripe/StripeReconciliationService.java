package com.jclinical.billing.domain.stripe;

import com.jclinical.billing.domain.model.AssignPlanCommand;
import com.jclinical.billing.domain.ports.out.TransactionRunnerPort;
import com.jclinical.core.plan.PlanSnapshot;
import com.jclinical.core.plan.PlanStatus;
import java.time.Instant;
import java.util.Optional;

/**
 * Red de seguridad de los webhooks: compara cada suscripción local con lo que Stripe dice hoy y
 * corrige lo que un evento perdido dejó mal. Reutiliza las reglas de {@link StripeBillingService}
 * emitiendo el mismo evento que Stripe debió mandar, así que el plan solo sube con una factura
 * pagada y una factura nunca se aplica dos veces. Cada suscripción se concilia en su propia
 * transacción, de modo que el cambio de plan y su evento de salida se guardan juntos o no se guardan.
 */
public class StripeReconciliationService {

    private final StripeBillingService billing;
    private final PlanAssignmentPort plans;
    private final SubscriptionRepositoryPort subscriptions;
    private final SubscriptionStatePort remoteState;
    private final TransactionRunnerPort transactions;

    public StripeReconciliationService(
            StripeBillingService billing,
            PlanAssignmentPort plans,
            SubscriptionRepositoryPort subscriptions,
            SubscriptionStatePort remoteState,
            TransactionRunnerPort transactions) {
        this.billing = billing;
        this.plans = plans;
        this.subscriptions = subscriptions;
        this.remoteState = remoteState;
        this.transactions = transactions;
    }

    /**
     * Compara cada suscripción conocida con el estado real en Stripe y corrige las que quedaron desfasadas
     * (por ejemplo, un webhook perdido). Cada suscripción va en su propia transacción: si una falla, las
     * demás se siguen revisando.
     *
     * @param now instante de referencia para las gracias y los vencimientos
     * @return cuántas se revisaron, cuántas se corrigieron y cuántas fallaron
     */
    public ReconcileResult reconcile(Instant now) {
        int checked = 0;
        int corrected = 0;
        int failed = 0;
        for (SubscriptionRecord record : subscriptions.findAll()) {
            checked++;
            try {
                if (transactions.inTransaction(() -> reconcileOne(record, now))) {
                    corrected++;
                }
            } catch (RuntimeException e) {
                failed++;
            }
        }
        return new ReconcileResult(checked, corrected, failed);
    }

    private boolean reconcileOne(SubscriptionRecord record, Instant now) {
        Optional<RemoteSubscription> remote = remoteState.fetch(record.subscriptionId());
        RemoteStatus status = remote.map(RemoteSubscription::status).orElse(RemoteStatus.CANCELED);
        Optional<PlanSnapshot> current = plans.currentPlan(record.clinicId());
        return switch (status) {
            case HEALTHY -> remote.filter(r -> r.latestInvoicePaid() && r.latestInvoiceId() != null)
                    .map(r -> reconcileHealthy(record, now, r, current))
                    .orElse(false);
            case PAST_DUE -> current.filter(plan -> plan.status() == PlanStatus.ACTIVE).isPresent()
                    && apply(record, now, BillingEventType.INVOICE_PAYMENT_FAILED, null);
            case CANCELED -> current.filter(plan -> plan.status() != PlanStatus.LAPSED).isPresent()
                    && apply(record, now, BillingEventType.SUBSCRIPTION_DELETED, null);
            case OTHER -> false;
        };
    }

    /**
     * Stripe dice que la suscripción está viva y su última factura pagada. Si esa factura aún no se
     * aplicó, se aplica; si ya se aplicó pero el plan local quedó en GRACE o LAPSED (un evento
     * perdido o un cambio manual), Stripe manda y el plan vuelve a ACTIVE.
     */
    private boolean reconcileHealthy(SubscriptionRecord record, Instant now, RemoteSubscription remote,
                                     Optional<PlanSnapshot> current) {
        if (apply(record, now, BillingEventType.INVOICE_PAID, remote)) {
            return true;
        }
        if (current.isEmpty() || current.get().status() == PlanStatus.ACTIVE) {
            return false;
        }
        PlanSnapshot plan = current.get();
        plans.assign(new AssignPlanCommand(record.clinicId(), plan.planCode(), PlanStatus.ACTIVE, plan.extraUsers(),
                plan.extraStorageBytes(), null, "Conciliacion con Stripe: suscripcion vigente y pagada"));
        subscriptions.save(new SubscriptionRecord(record.subscriptionId(), record.clinicId(), record.customerId(),
                record.planCode(), record.extraUsers(), record.extraStorageBytes(), record.lastStateEventAt(), null));
        return true;
    }

    private boolean apply(SubscriptionRecord record, Instant now, BillingEventType type, RemoteSubscription remote) {
        boolean withPlan = type == BillingEventType.INVOICE_PAID && remote != null;
        BillingEvent event = new BillingEvent(
                "reconcile-" + record.subscriptionId(),
                type,
                now,
                record.subscriptionId(),
                record.customerId(),
                withPlan ? remote.latestInvoiceId() : null,
                record.clinicId(),
                withPlan ? remote.planCode() : null,
                withPlan ? remote.extraUsers() : 0,
                withPlan ? remote.extraStorageBytes() : 0L,
                withPlan ? remote.amountPaidCents() : 0L,
                withPlan ? remote.currency() : null);
        return billing.handle(event) == HandleOutcome.APPLIED;
    }
}
