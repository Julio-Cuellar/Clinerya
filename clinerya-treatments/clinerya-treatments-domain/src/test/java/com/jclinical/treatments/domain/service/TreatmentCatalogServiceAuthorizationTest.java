package com.jclinical.treatments.domain.service;

import com.jclinical.core.domain.ClinicSpecialty;
import com.jclinical.core.security.ClinicAccessDeniedException;
import com.jclinical.core.security.StaffPermission;
import com.jclinical.core.security.StaffPermissionCheckerPort;
import com.jclinical.treatments.domain.model.TreatmentCatalogItem;
import com.jclinical.treatments.domain.ports.in.ManageTreatmentCatalogUseCase.CreateCatalogItemCommand;
import com.jclinical.treatments.domain.ports.in.ManageTreatmentCatalogUseCase.CatalogMaterialCommand;
import com.jclinical.treatments.domain.ports.in.ManageTreatmentCatalogUseCase.UpdateCatalogItemCommand;
import com.jclinical.treatments.domain.ports.out.InventoryMaterialPort;
import com.jclinical.treatments.domain.ports.out.TreatmentCatalogRepositoryPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Regresion de P3: antes, ClinicAccessInterceptor solo comprobaba pertenencia a la clinica,
 * asi que cualquier miembro activo podia dar de alta o modificar el catalogo de servicios.
 * Ahora se exige MANAGE_TREATMENT_CATALOG en el dominio.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TreatmentCatalogServiceAuthorizationTest {

    @Mock
    private TreatmentCatalogRepositoryPort catalogRepository;
    @Mock
    private InventoryMaterialPort inventoryMaterialPort;
    @Mock
    private StaffPermissionCheckerPort permissionChecker;

    @Mock
    private com.jclinical.treatments.domain.ports.out.ClinicSpecialtyPort clinicSpecialtyPort;

    private TreatmentCatalogService service;

    private UUID clinicId;
    private UUID actingUserId;

    @BeforeEach
    void setUp() {
        clinicId = UUID.randomUUID();
        actingUserId = UUID.randomUUID();
        service = new TreatmentCatalogService(
                catalogRepository, inventoryMaterialPort, permissionChecker, clinicSpecialtyPort);
    }

    @Test
    void deniesCreatingCatalogItemWithoutManagePermission() {
        CreateCatalogItemCommand command = new CreateCatalogItemCommand(
                "Limpieza", "PREVENTIVE", "desc", BigDecimal.TEN, 30, List.of());

        assertThrows(ClinicAccessDeniedException.class,
                () -> service.createCatalogItem(actingUserId, clinicId, command));

        verify(catalogRepository, never()).save(any());
    }

    @Test
    void deniesReadingCatalogWithoutViewPermission() {
        assertThrows(ClinicAccessDeniedException.class,
                () -> service.getCatalogItemsByClinic(actingUserId, clinicId, false));
    }

    @Test
    void deniesEveryOperationWhenActingUserIsNull() {
        assertThrows(ClinicAccessDeniedException.class,
                () -> service.getCatalogItemsByClinic(null, clinicId, false));
        verify(permissionChecker, never()).hasPermission(any(), any(), any());
    }

    @Test
    void allowsCreatingCatalogItemWhenPermissionGranted() {
        when(permissionChecker.hasPermission(clinicId, actingUserId, StaffPermission.MANAGE_TREATMENT_CATALOG))
                .thenReturn(true);
        when(catalogRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        CreateCatalogItemCommand command = new CreateCatalogItemCommand(
                "Limpieza", "PREVENTIVE", "desc", BigDecimal.TEN, 30, List.of());

        service.createCatalogItem(actingUserId, clinicId, command);

        verify(catalogRepository).save(any());
    }

    @Test
    void seedsOnlyMissingItemsAndReportsUnsupportedSpecialties() {
        when(permissionChecker.hasPermission(clinicId, actingUserId, StaffPermission.MANAGE_TREATMENT_CATALOG))
                .thenReturn(true);
        when(clinicSpecialtyPort.findByClinicId(clinicId)).thenReturn(Optional.of(ClinicSpecialty.MEDICINA_GENERAL));
        when(catalogRepository.findByClinicId(clinicId, true)).thenReturn(List.of(
                TreatmentCatalogItem.builder().name("  CONSULTA DE PRIMERA VEZ  ").active(false).build()));
        when(catalogRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        var result = service.seedCatalogForSpecialty(actingUserId, clinicId);

        assertEquals(8, result.created());
        assertEquals(1, result.skipped());
        assertEquals(8, result.items().size());
        assertTrue(result.items().stream().allMatch(TreatmentCatalogItem::isActive));

        when(clinicSpecialtyPort.findByClinicId(clinicId)).thenReturn(Optional.of(ClinicSpecialty.OTRA));
        assertThrows(IllegalArgumentException.class, () -> service.seedCatalogForSpecialty(actingUserId, clinicId));
    }

    @Test
    void mapsMaterialsOnCreateAndValidatesInventoryReferencesAndPrices() {
        when(permissionChecker.hasPermission(clinicId, actingUserId, StaffPermission.MANAGE_TREATMENT_CATALOG))
                .thenReturn(true);
        when(inventoryMaterialPort.findActiveMaterial(any(), org.mockito.ArgumentMatchers.eq(clinicId)))
                .thenReturn(Optional.of(new com.jclinical.treatments.domain.ports.out.InventoryMaterialPort.MaterialSnapshot(
                        UUID.randomUUID(), "Guantes", BigDecimal.ONE)));
        when(catalogRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        UUID materialId = UUID.randomUUID();
        when(inventoryMaterialPort.findActiveMaterial(materialId, clinicId)).thenReturn(Optional.of(
                new com.jclinical.treatments.domain.ports.out.InventoryMaterialPort.MaterialSnapshot(
                        materialId, "Guantes", new BigDecimal("0.85"))));

        TreatmentCatalogItem created = service.createCatalogItem(actingUserId, clinicId, new CreateCatalogItemCommand(
                "Limpieza", "PREVENTIVE", "Desc", BigDecimal.TEN, 30,
                List.of(new CatalogMaterialCommand(materialId, new BigDecimal("2")))));

        assertEquals("Guantes", created.getMaterials().getFirst().getMaterialName());
        assertEquals(new BigDecimal("2"), created.getMaterials().getFirst().getTypicalQuantity());
        assertTrue(service.createCatalogItem(actingUserId, clinicId,
                new CreateCatalogItemCommand("Consulta", "GENERAL", null, BigDecimal.ZERO, null, null)).getMaterials().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> service.createCatalogItem(actingUserId, clinicId,
                new CreateCatalogItemCommand(" ", "GENERAL", null, BigDecimal.ZERO, null, List.of())));
        assertThrows(IllegalArgumentException.class, () -> service.createCatalogItem(actingUserId, clinicId,
                new CreateCatalogItemCommand("Costo", "GENERAL", null, BigDecimal.ONE.negate(), null, List.of())));
        assertThrows(IllegalArgumentException.class, () -> service.createCatalogItem(actingUserId, clinicId,
                new CreateCatalogItemCommand("Sin material", "GENERAL", null, BigDecimal.ONE, null,
                        List.of(new CatalogMaterialCommand(null, BigDecimal.ONE)))));
        assertThrows(IllegalArgumentException.class, () -> service.createCatalogItem(actingUserId, clinicId,
                new CreateCatalogItemCommand("Cantidad cero", "GENERAL", null, BigDecimal.ONE, null,
                        List.of(new CatalogMaterialCommand(materialId, BigDecimal.ZERO)))));
    }

    @Test
    void updatesDeactivatesAndReadsCatalogItemsWithinTheClinic() {
        when(permissionChecker.hasPermission(clinicId, actingUserId, StaffPermission.MANAGE_TREATMENT_CATALOG))
                .thenReturn(true);
        when(permissionChecker.hasPermission(clinicId, actingUserId, StaffPermission.VIEW_TREATMENTS)).thenReturn(true);
        UUID itemId = UUID.randomUUID();
        TreatmentCatalogItem item = TreatmentCatalogItem.builder().id(itemId).clinicId(clinicId)
                .name("Antes").defaultPrice(BigDecimal.ONE).active(true).build();
        when(catalogRepository.findByIdAndClinicId(itemId, clinicId)).thenReturn(Optional.of(item));
        when(catalogRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(catalogRepository.findByClinicId(clinicId, false)).thenReturn(List.of(item));

        TreatmentCatalogItem updated = service.updateCatalogItem(actingUserId, itemId, clinicId,
                new UpdateCatalogItemCommand("Después", "RESTORATIVE", "Actualizado", BigDecimal.TEN, 45, List.of(), true));

        assertEquals("Después", updated.getName());
        assertEquals(BigDecimal.TEN, updated.getDefaultPrice());
        assertTrue(service.getCatalogItem(actingUserId, itemId, clinicId).isPresent());
        assertEquals(List.of(item), service.getCatalogItemsByClinic(actingUserId, clinicId, false));
        service.deactivateCatalogItem(actingUserId, itemId, clinicId);
        assertFalse(item.isActive());
        assertThrows(IllegalArgumentException.class, () -> service.updateCatalogItem(actingUserId,
                UUID.randomUUID(), clinicId,
                new UpdateCatalogItemCommand("x", "x", null, BigDecimal.ONE, null, null, true)));
    }
}
