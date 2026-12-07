package com.jclinical.billing.domain.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.jclinical.billing.domain.model.AssignPlanCommand;
import com.jclinical.billing.domain.model.ClinicEntitlement;
import com.jclinical.billing.domain.model.EntitlementAuditEntry;
import com.jclinical.billing.domain.ports.out.ClinicEntitlementRepositoryPort;
import com.jclinical.billing.domain.ports.out.EntitlementAuditPort;
import com.jclinical.core.plan.ClinicPlanCode;
import com.jclinical.core.plan.PlanSnapshot;
import com.jclinical.core.plan.PlanStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ClinicPlanServiceTest {

    private final UUID clinicId = UUID.randomUUID();
    private final UUID actor = UUID.randomUUID();
    private final FakeRepository repository = new FakeRepository();
    private final List<EntitlementAuditEntry> audit = new ArrayList<>();
    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-07T10:00:00Z"));
    private final List<String> outboxKeys = new ArrayList<>();
    private final List<Object> outboxEvents = new ArrayList<>();
    private ClinicPlanService service;

    @BeforeEach
    void setUp() {
        EntitlementAuditPort auditPort = audit::add;
        service = new ClinicPlanService(repository, auditPort, (key, event) -> {
            outboxKeys.add(key);
            outboxEvents.add(event);
        }, clock, Duration.ofSeconds(30));
    }

    @Test
    void clinicWithoutRowHasNoPlan() {
        assertTrue(service.findPlan(clinicId).isEmpty());
    }

    @Test
    void readsThePlanStoredForTheClinic() {
        repository.rows.put(clinicId, new ClinicEntitlement(clinicId, ClinicPlanCode.PRO, PlanStatus.ACTIVE, 2, 0L));

        PlanSnapshot snapshot = service.findPlan(clinicId).orElseThrow();

        assertEquals(ClinicPlanCode.PRO, snapshot.planCode());
        assertEquals(7, snapshot.userLimit());
    }

    @Test
    void cachesLookupsUntilTheTtlExpires() {
        repository.rows.put(clinicId, new ClinicEntitlement(clinicId, ClinicPlanCode.PLUS, PlanStatus.ACTIVE, 0, 0L));

        service.findPlan(clinicId);
        service.findPlan(clinicId);
        assertEquals(1, repository.reads.get());

        clock.advance(Duration.ofSeconds(31));
        service.findPlan(clinicId);
        assertEquals(2, repository.reads.get());
    }

    @Test
    void assigningAPlanInvalidatesTheCacheSoTheChangeIsVisibleImmediately() {
        assertTrue(service.findPlan(clinicId).isEmpty());

        service.assignPlan(new AssignPlanCommand(clinicId, ClinicPlanCode.MAX, PlanStatus.ACTIVE, 0, 0L, actor, "alta"));

        assertEquals(ClinicPlanCode.MAX, service.findPlan(clinicId).orElseThrow().planCode());
    }

    @Test
    void everyChangeIsAuditedWithPreviousAndNewValues() {
        service.assignPlan(new AssignPlanCommand(clinicId, ClinicPlanCode.PLUS, PlanStatus.ACTIVE, 0, 0L, actor, "alta"));
        service.assignPlan(new AssignPlanCommand(clinicId, ClinicPlanCode.PRO, PlanStatus.ACTIVE, 1, 0L, actor, "mejora"));

        assertEquals(2, audit.size());
        EntitlementAuditEntry first = audit.get(0);
        assertNull(first.fromPlan());
        assertEquals(ClinicPlanCode.PLUS, first.toPlan());
        assertEquals(clinicId, first.clinicId());
        assertEquals(actor, first.actorUserId());
        assertEquals("alta", first.reason());
        assertEquals(clock.instant(), first.occurredAt());

        EntitlementAuditEntry second = audit.get(1);
        assertEquals(ClinicPlanCode.PLUS, second.fromPlan());
        assertEquals(ClinicPlanCode.PRO, second.toPlan());
        assertEquals(1, second.extraUsers());
    }

    @Test
    void assignPlanReturnsTheNewSnapshot() {
        PlanSnapshot snapshot = service.assignPlan(
                new AssignPlanCommand(clinicId, ClinicPlanCode.PLUS, PlanStatus.GRACE, 3, 5L, actor, null));

        assertEquals(PlanStatus.GRACE, snapshot.status());
        assertEquals(5, snapshot.userLimit());
        assertFalse(repository.rows.isEmpty());
    }

    @Test
    void rejectsInvalidCommands() {
        assertThrows(IllegalArgumentException.class, () -> service.assignPlan(null));
        assertThrows(IllegalArgumentException.class, () -> service.assignPlan(
                new AssignPlanCommand(null, ClinicPlanCode.PLUS, PlanStatus.ACTIVE, 0, 0L, actor, null)));
        assertThrows(IllegalArgumentException.class, () -> service.assignPlan(
                new AssignPlanCommand(clinicId, null, PlanStatus.ACTIVE, 0, 0L, actor, null)));
        assertThrows(IllegalArgumentException.class, () -> service.assignPlan(
                new AssignPlanCommand(clinicId, ClinicPlanCode.PLUS, PlanStatus.ACTIVE, -1, 0L, actor, null)));
        assertTrue(audit.isEmpty());
    }

    @Test
    void findPlanWithNullClinicReturnsEmpty() {
        assertTrue(service.findPlan(null).isEmpty());
    }

    @Test
    void assigningAPlanEnqueuesAnEntitlementChangedEventWithThePreviousState() {
        service.assignPlan(new AssignPlanCommand(clinicId, ClinicPlanCode.PLUS, PlanStatus.ACTIVE, 0, 0L, actor, "alta"));
        service.assignPlan(new AssignPlanCommand(clinicId, ClinicPlanCode.PRO, PlanStatus.GRACE, 2, 10L, null, "cobro"));

        org.junit.jupiter.api.Assertions.assertEquals(
                List.of("billing.entitlement.changed", "billing.entitlement.changed"), outboxKeys);
        com.jclinical.core.events.BillingEntitlementChangedEvent first =
                (com.jclinical.core.events.BillingEntitlementChangedEvent) outboxEvents.get(0);
        org.junit.jupiter.api.Assertions.assertNull(first.previousStatus());
        com.jclinical.core.events.BillingEntitlementChangedEvent second =
                (com.jclinical.core.events.BillingEntitlementChangedEvent) outboxEvents.get(1);
        org.junit.jupiter.api.Assertions.assertEquals(clinicId, second.clinicId());
        org.junit.jupiter.api.Assertions.assertEquals("PRO", second.planCode());
        org.junit.jupiter.api.Assertions.assertEquals("GRACE", second.status());
        org.junit.jupiter.api.Assertions.assertEquals("PLUS", second.previousPlanCode());
        org.junit.jupiter.api.Assertions.assertEquals("ACTIVE", second.previousStatus());
        org.junit.jupiter.api.Assertions.assertEquals(2, second.extraUsers());
        org.junit.jupiter.api.Assertions.assertEquals(10L, second.extraStorageBytes());
        org.junit.jupiter.api.Assertions.assertEquals(clock.instant(), second.occurredAt());
        org.junit.jupiter.api.Assertions.assertNotEquals(first.sourceEventId(), second.sourceEventId());
    }

    @Test
    void aRejectedCommandEnqueuesNothing() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> service.assignPlan(null));

        org.junit.jupiter.api.Assertions.assertTrue(outboxKeys.isEmpty());
    }

    private static final class FakeRepository implements ClinicEntitlementRepositoryPort {
        final Map<UUID, ClinicEntitlement> rows = new HashMap<>();
        final AtomicInteger reads = new AtomicInteger();

        @Override
        public Optional<ClinicEntitlement> findByClinicId(UUID clinicId) {
            reads.incrementAndGet();
            return Optional.ofNullable(rows.get(clinicId));
        }

        @Override
        public ClinicEntitlement save(ClinicEntitlement entitlement) {
            rows.put(entitlement.clinicId(), entitlement);
            return entitlement;
        }
    }

    private static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant start) {
            this.now = start;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
