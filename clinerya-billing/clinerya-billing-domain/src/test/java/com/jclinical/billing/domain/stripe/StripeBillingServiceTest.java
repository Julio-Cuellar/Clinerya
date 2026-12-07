package com.jclinical.billing.domain.stripe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.jclinical.billing.domain.model.AssignPlanCommand;
import com.jclinical.billing.domain.ports.out.TransactionRunnerPort;
import com.jclinical.core.plan.ClinicPlanCode;
import com.jclinical.core.plan.PlanSnapshot;
import com.jclinical.core.plan.PlanStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class StripeBillingServiceTest {

    private static final Instant T0 = Instant.parse("2026-12-07T12:00:00Z");

    private final UUID clinicId = UUID.randomUUID();
    private final Map<String, SubscriptionRecord> store = new java.util.LinkedHashMap<>();
    private final List<AssignPlanCommand> assigned = new ArrayList<>();
    private final Set<String> appliedInvoices = new HashSet<>();
    private final List<String> invoiceChecks = new ArrayList<>();
    private PlanSnapshot current;
    private String failingSaveFor;
    private final List<String> outboxKeys = new ArrayList<>();
    private final List<Object> outboxEvents = new ArrayList<>();
    private int transactions;
    private StripeBillingService service;

    @BeforeEach
    void setUp() {
        PlanAssignmentPort plans = new PlanAssignmentPort() {
            @Override
            public Optional<PlanSnapshot> currentPlan(UUID id) {
                return Optional.ofNullable(current);
            }

            @Override
            public PlanSnapshot assign(AssignPlanCommand command) {
                assigned.add(command);
                current = new PlanSnapshot(command.planCode(), command.status(),
                        command.extraUsers(), command.extraStorageBytes());
                return current;
            }
        };
        AppliedInvoicePort invoices = invoiceId -> {
            invoiceChecks.add(invoiceId);
            return appliedInvoices.add(invoiceId);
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
                return store.values().stream()
                        .filter(r -> r.graceUntil() != null && !r.graceUntil().isAfter(now))
                        .toList();
            }

            @Override
            public List<SubscriptionRecord> findAll() {
                return List.copyOf(store.values());
            }

            @Override
            public void save(SubscriptionRecord record) {
                if (failingSaveFor != null && failingSaveFor.equals(record.subscriptionId())) {
                    throw new IllegalStateException("db down");
                }
                store.put(record.subscriptionId(), record);
            }
        };
        service = new StripeBillingService(plans, subscriptions, invoices, (key, outboxEvent) -> {
            outboxKeys.add(key);
            outboxEvents.add(outboxEvent);
        }, new TransactionRunnerPort() {
            @Override
            public <T> T inTransaction(java.util.function.Supplier<T> work) {
                transactions++;
                return work.get();
            }
        });
    }

    private BillingEvent event(BillingEventType type, long secondsAfterT0, String invoiceId, ClinicPlanCode plan) {
        return new BillingEvent("evt_" + type + secondsAfterT0, type, T0.plusSeconds(secondsAfterT0),
                "sub_1", "cus_1", invoiceId, clinicId, plan, 2, 0L, 59_900L, "mxn");
    }

    @Test
    void invoicePaidActivatesThePlanWithItsExtras() {
        HandleOutcome outcome = service.handle(event(BillingEventType.INVOICE_PAID, 0, "in_1", ClinicPlanCode.PRO));

        assertEquals(HandleOutcome.APPLIED, outcome);
        assertEquals(1, assigned.size());
        AssignPlanCommand command = assigned.get(0);
        assertEquals(ClinicPlanCode.PRO, command.planCode());
        assertEquals(PlanStatus.ACTIVE, command.status());
        assertEquals(2, command.extraUsers());
        assertEquals(clinicId, command.clinicId());
        assertNull(command.actorUserId());
        assertEquals(T0, store.get("sub_1").lastStateEventAt());
    }

    @Test
    void theSameInvoiceIsAppliedOnlyOnce() {
        service.handle(event(BillingEventType.INVOICE_PAID, 0, "in_1", ClinicPlanCode.PRO));
        HandleOutcome second = service.handle(event(BillingEventType.INVOICE_PAID, 5, "in_1", ClinicPlanCode.PRO));

        assertEquals(HandleOutcome.DUPLICATE_INVOICE, second);
        assertEquals(1, assigned.size());
    }

    @Test
    void checkoutCompletedAndSubscriptionUpdatedNeverGrantAccess() {
        HandleOutcome checkout = service.handle(event(BillingEventType.CHECKOUT_COMPLETED, 0, null, ClinicPlanCode.MAX));
        HandleOutcome updated = service.handle(event(BillingEventType.SUBSCRIPTION_UPDATED, 1, null, ClinicPlanCode.MAX));

        assertEquals(HandleOutcome.LINKED, checkout);
        assertEquals(HandleOutcome.LINKED, updated);
        assertTrue(assigned.isEmpty());
        assertEquals(clinicId, store.get("sub_1").clinicId());
        assertEquals("cus_1", store.get("sub_1").customerId());
    }

    @Test
    void linkEventsDoNotMakeALaterOlderInvoiceLookStale() {
        service.handle(event(BillingEventType.CHECKOUT_COMPLETED, 30, null, ClinicPlanCode.PRO));

        HandleOutcome paid = service.handle(event(BillingEventType.INVOICE_PAID, 10, "in_1", ClinicPlanCode.PRO));

        assertEquals(HandleOutcome.APPLIED, paid);
    }

    @Test
    void anOlderEventArrivingLateIsIgnored() {
        service.handle(event(BillingEventType.INVOICE_PAID, 0, "in_1", ClinicPlanCode.PRO));
        service.handle(event(BillingEventType.INVOICE_PAYMENT_FAILED, 100, null, null));

        HandleOutcome late = service.handle(event(BillingEventType.INVOICE_PAID, 50, "in_2", ClinicPlanCode.PRO));

        assertEquals(HandleOutcome.STALE, late);
        assertEquals(2, assigned.size());
        assertEquals(PlanStatus.GRACE, current.status());
        assertTrue(!invoiceChecks.contains("in_2"));
    }

    @Test
    void paymentFailureMovesAnActivePlanToGraceForSevenDays() {
        service.handle(event(BillingEventType.INVOICE_PAID, 0, "in_1", ClinicPlanCode.PRO));

        HandleOutcome outcome = service.handle(event(BillingEventType.INVOICE_PAYMENT_FAILED, 60, null, null));

        assertEquals(HandleOutcome.APPLIED, outcome);
        AssignPlanCommand grace = assigned.get(1);
        assertEquals(PlanStatus.GRACE, grace.status());
        assertEquals(ClinicPlanCode.PRO, grace.planCode());
        assertEquals(T0.plusSeconds(60).plus(Duration.ofDays(7)), store.get("sub_1").graceUntil());
    }

    @Test
    void aLatePaymentFailureNeverReopensALapsedPlan() {
        service.handle(event(BillingEventType.INVOICE_PAID, 0, "in_1", ClinicPlanCode.PRO));
        current = new PlanSnapshot(ClinicPlanCode.PRO, PlanStatus.LAPSED, 2, 0L);

        HandleOutcome outcome = service.handle(event(BillingEventType.INVOICE_PAYMENT_FAILED, 60, null, null));

        assertEquals(HandleOutcome.IGNORED, outcome);
        assertEquals(1, assigned.size());
        assertEquals(PlanStatus.LAPSED, current.status());
    }

    @Test
    void deletedSubscriptionLapsesThePlanKeepingItsCode() {
        service.handle(event(BillingEventType.INVOICE_PAID, 0, "in_1", ClinicPlanCode.MAX));

        HandleOutcome outcome = service.handle(event(BillingEventType.SUBSCRIPTION_DELETED, 90, null, null));

        assertEquals(HandleOutcome.APPLIED, outcome);
        assertEquals(PlanStatus.LAPSED, assigned.get(1).status());
        assertEquals(ClinicPlanCode.MAX, assigned.get(1).planCode());
    }

    @Test
    void failureOrDeletionForAClinicWithoutPlanIsIgnored() {
        assertEquals(HandleOutcome.IGNORED,
                service.handle(event(BillingEventType.INVOICE_PAYMENT_FAILED, 0, null, null)));
        assertEquals(HandleOutcome.IGNORED,
                service.handle(event(BillingEventType.SUBSCRIPTION_DELETED, 1, null, null)));
        assertTrue(assigned.isEmpty());
    }

    @Test
    void invoicePaidWithoutClinicOrPlanMappingIsIgnored() {
        BillingEvent unmapped = new BillingEvent("evt_x", BillingEventType.INVOICE_PAID, T0,
                "sub_9", "cus_9", "in_9", null, null, 0, 0L);

        assertEquals(HandleOutcome.IGNORED, service.handle(unmapped));
        assertTrue(assigned.isEmpty());
    }

    @Test
    void invoicePaidFallsBackToTheStoredLinkWhenMetadataIsMissing() {
        service.handle(event(BillingEventType.CHECKOUT_COMPLETED, 0, null, ClinicPlanCode.PLUS));
        BillingEvent bare = new BillingEvent("evt_p", BillingEventType.INVOICE_PAID, T0.plusSeconds(5),
                "sub_1", "cus_1", "in_1", null, null, 0, 0L);

        HandleOutcome outcome = service.handle(bare);

        assertEquals(HandleOutcome.APPLIED, outcome);
        assertEquals(ClinicPlanCode.PLUS, assigned.get(0).planCode());
        assertEquals(clinicId, assigned.get(0).clinicId());
    }

    @Test
    void graceThatRanOutLapsesThePlanAndClearsTheDeadline() {
        service.handle(event(BillingEventType.INVOICE_PAID, 0, "in_1", ClinicPlanCode.PRO));
        service.handle(event(BillingEventType.INVOICE_PAYMENT_FAILED, 60, null, null));
        Instant deadline = store.get("sub_1").graceUntil();

        GraceExpiryResult result = service.expireGrace(deadline);

        assertEquals(1, result.expired());
        assertEquals(0, result.failed());
        AssignPlanCommand lapsed = assigned.get(assigned.size() - 1);
        assertEquals(PlanStatus.LAPSED, lapsed.status());
        assertEquals(ClinicPlanCode.PRO, lapsed.planCode());
        assertEquals(2, lapsed.extraUsers());
        assertNull(lapsed.actorUserId());
        assertNull(store.get("sub_1").graceUntil());
        assertEquals(PlanStatus.LAPSED, current.status());
    }

    @Test
    void graceStillRunningIsLeftAlone() {
        service.handle(event(BillingEventType.INVOICE_PAID, 0, "in_1", ClinicPlanCode.PRO));
        service.handle(event(BillingEventType.INVOICE_PAYMENT_FAILED, 60, null, null));
        Instant deadline = store.get("sub_1").graceUntil();

        GraceExpiryResult result = service.expireGrace(deadline.minusSeconds(1));

        assertEquals(0, result.expired());
        assertEquals(PlanStatus.GRACE, current.status());
        assertEquals(deadline, store.get("sub_1").graceUntil());
    }

    @Test
    void anExpiredDeadlineNeverDowngradesAPlanThatIsNoLongerInGrace() {
        service.handle(event(BillingEventType.INVOICE_PAID, 0, "in_1", ClinicPlanCode.PRO));
        service.handle(event(BillingEventType.INVOICE_PAYMENT_FAILED, 60, null, null));
        Instant deadline = store.get("sub_1").graceUntil();
        current = new PlanSnapshot(ClinicPlanCode.PRO, PlanStatus.ACTIVE, 2, 0L);
        int before = assigned.size();

        GraceExpiryResult result = service.expireGrace(deadline.plusSeconds(10));

        assertEquals(0, result.expired());
        assertEquals(before, assigned.size());
        assertEquals(PlanStatus.ACTIVE, current.status());
        assertNull(store.get("sub_1").graceUntil());
    }

    @Test
    void oneFailingSubscriptionDoesNotStopTheOthers() {
        service.handle(event(BillingEventType.INVOICE_PAID, 0, "in_1", ClinicPlanCode.PRO));
        service.handle(event(BillingEventType.INVOICE_PAYMENT_FAILED, 60, null, null));
        Instant deadline = store.get("sub_1").graceUntil();
        UUID otherClinic = UUID.randomUUID();
        store.put("sub_2", new SubscriptionRecord("sub_2", otherClinic, "cus_2", ClinicPlanCode.PLUS, 0, 0L,
                T0, deadline.minusSeconds(5)));
        failingSaveFor = "sub_2";

        GraceExpiryResult result = service.expireGrace(deadline);

        assertEquals(1, result.expired());
        assertEquals(1, result.failed());
        assertNull(store.get("sub_1").graceUntil());
    }

    @Test
    void anAppliedInvoiceEnqueuesOnePaidEventKeyedByTheInvoice() {
        service.handle(event(BillingEventType.INVOICE_PAID, 0, "in_1", ClinicPlanCode.PRO));

        assertEquals(List.of("billing.invoice.paid"), outboxKeys);
        com.jclinical.core.events.BillingInvoicePaidEvent paid =
                (com.jclinical.core.events.BillingInvoicePaidEvent) outboxEvents.get(0);
        assertEquals("stripe-invoice:in_1", paid.sourceEventId());
        assertEquals(clinicId, paid.clinicId());
        assertEquals("sub_1", paid.subscriptionId());
        assertEquals("in_1", paid.invoiceId());
        assertEquals("PRO", paid.planCode());
        assertEquals(59_900L, paid.amountPaidCents());
        assertEquals("mxn", paid.currency());
        assertEquals(T0, paid.paidAt());
    }

    @Test
    void aDuplicateOrStaleInvoiceEnqueuesNothing() {
        service.handle(event(BillingEventType.INVOICE_PAID, 0, "in_1", ClinicPlanCode.PRO));
        service.handle(event(BillingEventType.INVOICE_PAID, 5, "in_1", ClinicPlanCode.PRO));
        service.handle(event(BillingEventType.INVOICE_PAYMENT_FAILED, 100, null, null));
        outboxKeys.clear();
        outboxEvents.clear();

        service.handle(event(BillingEventType.INVOICE_PAID, 50, "in_2", ClinicPlanCode.PRO));

        assertTrue(outboxKeys.isEmpty());
    }

    @Test
    void anAppliedPaymentFailureEnqueuesTheFailureWithItsGraceDeadline() {
        service.handle(event(BillingEventType.INVOICE_PAID, 0, "in_1", ClinicPlanCode.PRO));
        outboxKeys.clear();
        outboxEvents.clear();

        service.handle(event(BillingEventType.INVOICE_PAYMENT_FAILED, 60, "in_2", null));

        assertEquals(List.of("billing.invoice.payment_failed"), outboxKeys);
        com.jclinical.core.events.BillingPaymentFailedEvent failed =
                (com.jclinical.core.events.BillingPaymentFailedEvent) outboxEvents.get(0);
        assertEquals("stripe-event:evt_INVOICE_PAYMENT_FAILED60", failed.sourceEventId());
        assertEquals(clinicId, failed.clinicId());
        assertEquals("in_2", failed.invoiceId());
        assertEquals("PRO", failed.planCode());
        assertEquals(T0.plusSeconds(60).plus(Duration.ofDays(7)), failed.graceUntil());
    }

    @Test
    void aFailureOnAPlanThatCannotEnterGraceEnqueuesNothing() {
        service.handle(event(BillingEventType.INVOICE_PAYMENT_FAILED, 60, null, null));

        assertTrue(outboxKeys.isEmpty());
    }

    @Test
    void eachExpiredGraceRunsInsideItsOwnTransaction() {
        service.handle(event(BillingEventType.INVOICE_PAID, 0, "in_1", ClinicPlanCode.PRO));
        service.handle(event(BillingEventType.INVOICE_PAYMENT_FAILED, 60, null, null));
        Instant deadline = store.get("sub_1").graceUntil();
        transactions = 0;

        service.expireGrace(deadline);

        assertEquals(1, transactions);
    }
}
