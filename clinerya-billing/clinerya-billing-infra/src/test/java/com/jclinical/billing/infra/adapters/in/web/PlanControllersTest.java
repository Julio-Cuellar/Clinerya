package com.jclinical.billing.infra.adapters.in.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.jclinical.billing.domain.model.AssignPlanCommand;
import com.jclinical.billing.infra.adapters.in.web.dto.AssignPlanRequest;
import com.jclinical.billing.infra.adapters.in.web.dto.ClinicPlanResponse;
import com.jclinical.billing.infra.adapters.in.web.dto.PlanCatalogResponse;
import com.jclinical.billing.infra.adapters.in.web.dto.PlanUsageResponse;
import com.jclinical.billing.infra.config.TransactionalPlanAssigner;
import com.jclinical.core.plan.ClinicPlanCode;
import com.jclinical.core.plan.ClinicPlanEntitlementPort;
import com.jclinical.core.plan.PlanSnapshot;
import com.jclinical.core.plan.PlanStatus;
import com.jclinical.core.plan.PlanUsagePort;
import com.jclinical.core.security.PlatformAccessDeniedException;
import com.jclinical.users.domain.model.User;
import com.jclinical.users.infra.security.CurrentUserResolver;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PlanControllersTest {

    private static final long GIB = 1024L * 1024L * 1024L;

    private final UUID clinicId = UUID.randomUUID();
    private final CurrentUserResolver resolver = mock(CurrentUserResolver.class);
    private final ClinicPlanEntitlementPort planPort = mock(ClinicPlanEntitlementPort.class);
    private final PlanUsagePort usagePort = mock(PlanUsagePort.class);

    // ---------- catalogo ----------

    @Test
    void catalogListsTheThreePlansWithPricesLimitsAndModules() {
        PlanCatalogResponse catalog = new PlanController().catalog().getBody();

        assertEquals(3, catalog.plans().size());
        var plus = catalog.plans().get(0);
        assertEquals("PLUS", plus.code());
        assertEquals("Plus", plus.name());
        assertEquals(399, plus.monthlyPriceMxn());
        assertEquals(2, plus.includedUsers());
        assertEquals(1, plus.maxRooms());
        assertEquals(10 * GIB, plus.includedStorageBytes());
        assertEquals(52, plus.permissionCount());
        assertTrue(plus.modules().contains("Agenda"));
        assertTrue(plus.modules().contains("Chatbot"));
        assertFalse(plus.modules().contains("Pagos con CoDi"));
        assertFalse(plus.modules().contains("Nómina"));

        var pro = catalog.plans().get(1);
        assertEquals("PRO", pro.code());
        assertEquals(899, pro.monthlyPriceMxn());
        assertTrue(pro.modules().contains("Chatbot"));
        assertTrue(pro.modules().contains("Pagos con CoDi"));

        var max = catalog.plans().get(2);
        assertEquals(2900, max.monthlyPriceMxn());
        assertNull(max.maxRooms());
        assertEquals(500 * GIB, max.includedStorageBytes());
        assertTrue(max.modules().contains("Chatbot"));
        assertTrue(max.modules().contains("Pagos con CoDi"));
        assertTrue(max.modules().contains("Nómina"));
        assertEquals(50, catalog.extraUserMonthlyMxn());
        assertEquals(4, catalog.storagePackages().size());
        assertEquals(20, catalog.storagePackages().get(0).gib());
        assertEquals(25, catalog.storagePackages().get(0).monthlyMxn());
    }

    @Test
    void publicPlansExposeTheSameCatalogWithoutAnyClinicData() {
        PlanController controller = new PlanController();

        assertEquals(controller.catalog().getBody(), controller.publicPlans().getBody());
    }

    // ---------- plan de la clinica ----------

    @Test
    void clinicPlanReportsPlanStatusAndEffectiveLimits() {
        when(planPort.findPlanOrEmpty(clinicId))
                .thenReturn(Optional.of(new PlanSnapshot(ClinicPlanCode.PRO, PlanStatus.GRACE, 2, 10 * GIB)));

        ClinicPlanResponse response = controller().getPlan(clinicId).getBody();

        assertTrue(response.hasPlan());
        assertEquals("PRO", response.planCode());
        assertEquals("Pro", response.planName());
        assertEquals("GRACE", response.status());
        assertEquals(7, response.userLimit());
        assertEquals(3, response.roomLimit());
        assertEquals(30 * GIB, response.storageLimitBytes());
        verify(resolver).getCurrentUserId();
    }

    @Test
    void clinicWithoutPlanSaysSoInsteadOfInventingOne() {
        when(planPort.findPlanOrEmpty(clinicId)).thenReturn(Optional.empty());

        ClinicPlanResponse response = controller().getPlan(clinicId).getBody();

        assertFalse(response.hasPlan());
        assertNull(response.planCode());
        assertNull(response.userLimit());
    }

    @Test
    void usageCombinesConsumptionWithTheLimits() {
        when(planPort.findPlanOrEmpty(clinicId))
                .thenReturn(Optional.of(new PlanSnapshot(ClinicPlanCode.PLUS, PlanStatus.ACTIVE, 0, 0L)));
        when(usagePort.usageOf(clinicId)).thenReturn(new PlanUsagePort.PlanUsage(2, 1, 5 * GIB));

        PlanUsageResponse response = controller().getUsage(clinicId).getBody();

        assertEquals(2, response.collaborators());
        assertEquals(2, response.userLimit());
        assertEquals(1, response.activeRooms());
        assertEquals(1, response.roomLimit());
        assertEquals(5 * GIB, response.storageBytes());
        assertEquals(10 * GIB, response.storageLimitBytes());
    }

    @Test
    void usageOnMaxHasNoRoomCapAndFiveHundredGibOfStorage() {
        when(planPort.findPlanOrEmpty(clinicId))
                .thenReturn(Optional.of(new PlanSnapshot(ClinicPlanCode.MAX, PlanStatus.ACTIVE, 0, 0L)));
        when(usagePort.usageOf(clinicId)).thenReturn(new PlanUsagePort.PlanUsage(3, 9, 99 * GIB));

        PlanUsageResponse response = controller().getUsage(clinicId).getBody();

        assertNull(response.roomLimit());
        assertEquals(500 * GIB, response.storageLimitBytes());
        assertEquals(10, response.userLimit());
    }

    // ---------- asignacion manual ----------

    @Test
    void manualAssignmentRequiresPlatformAdmin() {
        TransactionalPlanAssigner assigner = mock(TransactionalPlanAssigner.class);
        when(resolver.getCurrentUser()).thenReturn(User.builder().id(UUID.randomUUID()).platformAdmin(false).build());

        assertThrows(PlatformAccessDeniedException.class, () -> new PlatformPlanController(assigner, resolver)
                .assign(clinicId, new AssignPlanRequest("PRO", null, 0, 0L, "prueba")));

        verify(assigner, never()).assign(any());
    }

    @Test
    void platformAdminAssignsAnyOfTheThreePlansWithoutStripe() {
        TransactionalPlanAssigner assigner = mock(TransactionalPlanAssigner.class);
        UUID adminId = UUID.randomUUID();
        when(resolver.getCurrentUser()).thenReturn(User.builder().id(adminId).platformAdmin(true).build());
        when(assigner.assign(any())).thenReturn(new PlanSnapshot(ClinicPlanCode.MAX, PlanStatus.ACTIVE, 1, 0L));

        var response = new PlatformPlanController(assigner, resolver)
                .assign(clinicId, new AssignPlanRequest("max", null, 1, 0L, "demo"));

        assertEquals(200, response.getStatusCode().value());
        assertEquals("MAX", response.getBody().planCode());
        verify(assigner).assign(new AssignPlanCommand(
                clinicId, ClinicPlanCode.MAX, PlanStatus.ACTIVE, 1, 0L, adminId, "demo"));
    }

    @Test
    void manualAssignmentRejectsUnknownPlansAndStatuses() {
        TransactionalPlanAssigner assigner = mock(TransactionalPlanAssigner.class);
        when(resolver.getCurrentUser()).thenReturn(User.builder().id(UUID.randomUUID()).platformAdmin(true).build());
        PlatformPlanController controller = new PlatformPlanController(assigner, resolver);

        assertThrows(IllegalArgumentException.class,
                () -> controller.assign(clinicId, new AssignPlanRequest("ESENCIAL", null, 0, 0L, null)));
        assertThrows(IllegalArgumentException.class,
                () -> controller.assign(clinicId, new AssignPlanRequest("PRO", "BROKEN", 0, 0L, null)));
        assertThrows(IllegalArgumentException.class,
                () -> controller.assign(clinicId, new AssignPlanRequest(null, null, 0, 0L, null)));
        verify(assigner, never()).assign(any());
    }

    @Test
    void availabilityProbeIsOnlyOpenToPlatformAdmins() {
        TransactionalPlanAssigner assigner = mock(TransactionalPlanAssigner.class);
        PlatformPlanController controller = new PlatformPlanController(assigner, resolver);

        when(resolver.getCurrentUser()).thenReturn(User.builder().id(UUID.randomUUID()).platformAdmin(false).build());
        assertThrows(PlatformAccessDeniedException.class, () -> controller.availability(clinicId));

        when(resolver.getCurrentUser()).thenReturn(User.builder().id(UUID.randomUUID()).platformAdmin(true).build());
        assertEquals(204, controller.availability(clinicId).getStatusCode().value());
        verify(assigner, never()).assign(any());
    }

    private ClinicPlanController controller() {
        return new ClinicPlanController(planPort, usagePort, resolver);
    }
}
