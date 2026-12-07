package com.jclinical.billing.domain.stripe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.jclinical.billing.domain.model.AssignPlanCommand;
import com.jclinical.billing.domain.ports.out.TransactionRunnerPort;
import com.jclinical.core.plan.ClinicPlanCode;
import com.jclinical.core.plan.PlanSnapshot;
import com.jclinical.core.plan.PlanStatus;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class StripeReconciliationServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-08T03:00:00Z");

    private final UUID clinicId = UUID.randomUUID();
    private final Map<String, SubscriptionRecord> store = new LinkedHashMap<>();
    private final Map<String, PlanSnapshot> plansByClinic = new LinkedHashMap<>();
    private final List<AssignPlanCommand> assigned = new ArrayList<>();
    private final Set<String> appliedInvoices = new HashSet<>();
    private final Map<String, RemoteSubscription> remote = new LinkedHashMap<>();
    private final Set<String> failingFetch = new HashSet<>();
    private final List<String> outboxKeys = new ArrayList<>();
    private final List<Object> outboxEvents = new ArrayList<>();
    private int transactions;
    private StripeReconciliationService service;

    @BeforeEach
    void setUp() {
        PlanAssignmentPort plans = new PlanAssignmentPort() {
            @Override
            public Optional<PlanSnapshot> currentPlan(UUID id) {
                return Optional.ofNullable(plansByClinic.get(id.toString()));
            }

            @Override
            public PlanSnapshot assign(AssignPlanCommand command) {
                assigned.add(command);
                PlanSnapshot snapshot = new PlanSnapshot(command.planCode(), command.status(),
                        command.extraUsers(), command.extraStorageBytes());
                plansByClinic.put(command.clinicId().toString(), snapshot);
                return snapshot;
            }
        };
        SubscriptionRepositoryPort subscriptions = new SubscriptionRepositoryPort() {
            @Override
            public Optional<SubscriptionRecord> findBySubscriptionId(String id) {
                return Optional.ofNullable(store.get(id));
            }

            @Override
            public Optional<SubscriptionRecord> findByClinicId(UUID id) {
                return store.values().stream().filter(r -> id.equals(r.clinicId())).findFirst();
            }

            @Override
            public List<SubscriptionRecord> findGraceExpiredBy(Instant now) {
                return List.of();
            }

            @Override
            public List<SubscriptionRecord> findAll() {
                return List.copyOf(store.values());
            }

            @Override
            public void save(SubscriptionRecord record) {
                store.put(record.subscriptionId(), record);
            }
        };
        TransactionRunnerPort runner = new TransactionRunnerPort() {
            @Override
            public <T> T inTransaction(java.util.function.Supplier<T> work) {
                transactions++;
                return work.get();
            }
        };
        StripeBillingService billing = new StripeBillingService(plans, subscriptions, appliedInvoices::add,
                (key, outboxEvent) -> {
                    outboxKeys.add(key);
                    outboxEvents.add(outboxEvent);
                }, runner);
        SubscriptionStatePort state = subscriptionId -> {
            if (failingFetch.contains(subscriptionId)) {
                throw new IllegalStateException("stripe down");
            }
            return Optional.ofNullable(remote.get(subscriptionId));
        };
        service = new StripeReconciliationService(billing, plans, subscriptions, state, runner);
        store.put("sub_1", new SubscriptionRecord("sub_1", clinicId, "cus_1", ClinicPlanCode.PRO, 2, 0L,
                NOW.minusSeconds(86_400), null));
    }

    private void local(PlanStatus status) {
        plansByClinic.put(clinicId.toString(), new PlanSnapshot(ClinicPlanCode.PRO, status, 2, 0L));
    }

    private RemoteSubscription remote(RemoteStatus status, String invoiceId, boolean paid) {
        return new RemoteSubscription("sub_1", status, invoiceId, paid, ClinicPlanCode.PRO, 2, 0L, 59_900L, "mxn");
    }

    @Test
    void aPaidInvoiceTheWebhookMissedActivatesThePlan() {
        remote.put("sub_1", remote(RemoteStatus.HEALTHY, "in_9", true));

        ReconcileResult result = service.reconcile(NOW);

        assertEquals(1, result.checked());
        assertEquals(1, result.corrected());
        assertEquals(PlanStatus.ACTIVE, assigned.get(0).status());
        assertEquals(ClinicPlanCode.PRO, assigned.get(0).planCode());
        assertTrue(appliedInvoices.contains("in_9"));
    }

    @Test
    void anInvoiceAlreadyAppliedChangesNothing() {
        appliedInvoices.add("in_9");
        local(PlanStatus.ACTIVE);
        remote.put("sub_1", remote(RemoteStatus.HEALTHY, "in_9", true));

        ReconcileResult result = service.reconcile(NOW);

        assertEquals(0, result.corrected());
        assertTrue(assigned.isEmpty());
    }

    @Test
    void aHealthySubscriptionWithoutAPaidInvoiceNeverGrantsAccess() {
        remote.put("sub_1", remote(RemoteStatus.HEALTHY, "in_9", false));

        ReconcileResult result = service.reconcile(NOW);

        assertEquals(0, result.corrected());
        assertTrue(assigned.isEmpty());
    }

    @Test
    void aPastDueSubscriptionMovesAnActivePlanToGrace() {
        local(PlanStatus.ACTIVE);
        remote.put("sub_1", remote(RemoteStatus.PAST_DUE, "in_9", false));

        ReconcileResult result = service.reconcile(NOW);

        assertEquals(1, result.corrected());
        assertEquals(PlanStatus.GRACE, assigned.get(0).status());
        assertEquals(NOW.plus(StripeBillingService.GRACE_PERIOD), store.get("sub_1").graceUntil());
    }

    @Test
    void aPlanAlreadyInGraceKeepsItsOriginalDeadlineDayAfterDay() {
        local(PlanStatus.GRACE);
        Instant deadline = NOW.plusSeconds(3 * 86_400);
        store.put("sub_1", new SubscriptionRecord("sub_1", clinicId, "cus_1", ClinicPlanCode.PRO, 2, 0L,
                NOW.minusSeconds(3600), deadline));
        remote.put("sub_1", remote(RemoteStatus.PAST_DUE, "in_9", false));

        ReconcileResult result = service.reconcile(NOW);

        assertEquals(0, result.corrected());
        assertTrue(assigned.isEmpty());
        assertEquals(deadline, store.get("sub_1").graceUntil());
    }

    @Test
    void aCanceledSubscriptionLapsesAPlanThatWasStillOpen() {
        local(PlanStatus.ACTIVE);
        remote.put("sub_1", remote(RemoteStatus.CANCELED, "in_9", true));

        ReconcileResult result = service.reconcile(NOW);

        assertEquals(1, result.corrected());
        assertEquals(PlanStatus.LAPSED, assigned.get(0).status());
    }

    @Test
    void aSubscriptionThatNoLongerExistsInStripeLapsesTheOpenPlan() {
        local(PlanStatus.ACTIVE);

        ReconcileResult result = service.reconcile(NOW);

        assertEquals(1, result.corrected());
        assertEquals(PlanStatus.LAPSED, assigned.get(0).status());
    }

    @Test
    void aPlanAlreadyLapsedIsNotTouchedAgain() {
        local(PlanStatus.LAPSED);
        remote.put("sub_1", remote(RemoteStatus.CANCELED, "in_9", true));

        ReconcileResult result = service.reconcile(NOW);

        assertEquals(0, result.corrected());
        assertTrue(assigned.isEmpty());
    }

    @Test
    void anUnknownStripeStateIsLeftAlone() {
        local(PlanStatus.ACTIVE);
        remote.put("sub_1", remote(RemoteStatus.OTHER, null, false));

        ReconcileResult result = service.reconcile(NOW);

        assertEquals(0, result.corrected());
        assertTrue(assigned.isEmpty());
    }

    @Test
    void aStripeFailureOnOneSubscriptionDoesNotStopTheRest() {
        UUID other = UUID.randomUUID();
        store.put("sub_0", new SubscriptionRecord("sub_0", other, "cus_0", ClinicPlanCode.PLUS, 0, 0L, null, null));
        failingFetch.add("sub_0");
        local(PlanStatus.ACTIVE);
        remote.put("sub_1", remote(RemoteStatus.CANCELED, "in_9", true));

        ReconcileResult result = service.reconcile(NOW);

        assertEquals(2, result.checked());
        assertEquals(1, result.corrected());
        assertEquals(1, result.failed());
    }

    @Test
    void aPlanLapsedLocallyWhileStripeIsHealthyAndPaidIsReactivated() {
        appliedInvoices.add("in_9");
        local(PlanStatus.LAPSED);
        remote.put("sub_1", remote(RemoteStatus.HEALTHY, "in_9", true));

        ReconcileResult result = service.reconcile(NOW);

        assertEquals(1, result.corrected());
        assertEquals(PlanStatus.ACTIVE, assigned.get(0).status());
        assertEquals(ClinicPlanCode.PRO, assigned.get(0).planCode());
    }

    @Test
    void aPlanInGraceWhileStripeIsHealthyAndPaidIsReactivatedAndLosesItsDeadline() {
        appliedInvoices.add("in_9");
        local(PlanStatus.GRACE);
        store.put("sub_1", new SubscriptionRecord("sub_1", clinicId, "cus_1", ClinicPlanCode.PRO, 2, 0L,
                NOW.minusSeconds(3600), NOW.plusSeconds(86_400)));
        remote.put("sub_1", remote(RemoteStatus.HEALTHY, "in_9", true));

        ReconcileResult result = service.reconcile(NOW);

        assertEquals(1, result.corrected());
        assertEquals(PlanStatus.ACTIVE, assigned.get(0).status());
        org.junit.jupiter.api.Assertions.assertNull(store.get("sub_1").graceUntil());
    }

    @Test
    void anInvoiceAppliedByTheReconciliationEnqueuesItsPaidEventWithTheStripeAmount() {
        remote.put("sub_1", remote(RemoteStatus.HEALTHY, "in_9", true));

        service.reconcile(NOW);

        assertEquals(List.of("billing.invoice.paid"), outboxKeys);
        com.jclinical.core.events.BillingInvoicePaidEvent paid =
                (com.jclinical.core.events.BillingInvoicePaidEvent) outboxEvents.get(0);
        assertEquals("stripe-invoice:in_9", paid.sourceEventId());
        assertEquals(59_900L, paid.amountPaidCents());
        assertEquals("mxn", paid.currency());
    }

    @Test
    void eachSubscriptionIsReconciledInsideItsOwnTransaction() {
        remote.put("sub_1", remote(RemoteStatus.HEALTHY, "in_9", true));

        service.reconcile(NOW);

        assertEquals(1, transactions);
    }
}
