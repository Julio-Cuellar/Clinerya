package com.jclinical.billing.infra.adapters.out.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.jclinical.billing.domain.model.ClinicEntitlement;
import com.jclinical.billing.domain.model.EntitlementAuditEntry;
import com.jclinical.core.plan.ClinicPlanCode;
import com.jclinical.core.plan.PlanStatus;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class BillingSqlAdaptersTest {

    private final UUID clinicId = UUID.randomUUID();

    @Test
    void entitlementAdapterMapsEntityToDomainAndBack() {
        var spring = mock(SpringDataClinicEntitlementRepository.class);
        var adapter = new SqlClinicEntitlementRepository(spring);
        var entity = new ClinicEntitlementEntity();
        entity.setClinicId(clinicId);
        entity.setPlanCode("PRO");
        entity.setStatus("GRACE");
        entity.setExtraUsers(2);
        entity.setExtraStorageBytes(1024L);
        when(spring.findById(clinicId)).thenReturn(Optional.of(entity));
        when(spring.save(any(ClinicEntitlementEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        ClinicEntitlement found = adapter.findByClinicId(clinicId).orElseThrow();
        assertEquals(ClinicPlanCode.PRO, found.planCode());
        assertEquals(PlanStatus.GRACE, found.status());
        assertEquals(2, found.extraUsers());
        assertEquals(1024L, found.extraStorageBytes());

        ClinicEntitlement saved = adapter.save(new ClinicEntitlement(clinicId, ClinicPlanCode.MAX, PlanStatus.ACTIVE, 0, 0L));
        assertEquals(ClinicPlanCode.MAX, saved.planCode());
        var captor = ArgumentCaptor.forClass(ClinicEntitlementEntity.class);
        verify(spring).save(captor.capture());
        assertEquals("MAX", captor.getValue().getPlanCode());
    }

    @Test
    void entitlementAdapterReturnsEmptyWhenThereIsNoRow() {
        var spring = mock(SpringDataClinicEntitlementRepository.class);
        when(spring.findById(clinicId)).thenReturn(Optional.empty());

        assertTrue(new SqlClinicEntitlementRepository(spring).findByClinicId(clinicId).isEmpty());
    }

    @Test
    void auditAdapterPersistsEveryField() {
        var spring = mock(SpringDataEntitlementAuditRepository.class);
        var adapter = new SqlEntitlementAuditAdapter(spring);
        UUID actor = UUID.randomUUID();
        Instant at = Instant.parse("2026-12-07T10:00:00Z");

        adapter.record(new EntitlementAuditEntry(clinicId, null, null, ClinicPlanCode.PLUS, PlanStatus.ACTIVE, 1, 2L, actor, "alta", at));

        var captor = ArgumentCaptor.forClass(EntitlementAuditEntity.class);
        verify(spring).save(captor.capture());
        EntitlementAuditEntity saved = captor.getValue();
        assertEquals(clinicId, saved.getClinicId());
        assertNull(saved.getFromPlan());
        assertEquals("PLUS", saved.getToPlan());
        assertEquals("ACTIVE", saved.getToStatus());
        assertEquals(1, saved.getExtraUsers());
        assertEquals(2L, saved.getExtraStorageBytes());
        assertEquals(actor, saved.getActorUserId());
        assertEquals("alta", saved.getReason());
        assertEquals(at, saved.getOccurredAt());
    }

    @Test
    void auditAdapterKeepsPreviousPlanWhenPresent() {
        var spring = mock(SpringDataEntitlementAuditRepository.class);
        new SqlEntitlementAuditAdapter(spring).record(new EntitlementAuditEntry(
                clinicId, ClinicPlanCode.PLUS, PlanStatus.ACTIVE, ClinicPlanCode.PRO, PlanStatus.ACTIVE, 0, 0L, null, null, Instant.now()));

        var captor = ArgumentCaptor.forClass(EntitlementAuditEntity.class);
        verify(spring).save(captor.capture());
        assertEquals("PLUS", captor.getValue().getFromPlan());
        assertEquals("ACTIVE", captor.getValue().getFromStatus());
        assertNull(captor.getValue().getActorUserId());
    }
}
