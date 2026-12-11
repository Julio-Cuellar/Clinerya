package com.jclinical.inventory.domain.service;

import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.core.events.MermaCaducidadEvent;
import com.jclinical.core.security.ClinicAccessDeniedException;
import com.jclinical.core.security.StaffPermission;
import com.jclinical.core.security.StaffPermissionCheckerPort;
import com.jclinical.inventory.domain.model.InventoryBatch;
import com.jclinical.inventory.domain.model.InventoryMovement;
import com.jclinical.inventory.domain.model.Material;
import com.jclinical.inventory.domain.model.MovementType;
import com.jclinical.inventory.domain.ports.in.ManageInventoryMovementUseCase.RegisterMovementCommand;
import com.jclinical.inventory.domain.ports.in.ManageInventoryMovementUseCase.RegisterUsageExitCommand;
import com.jclinical.inventory.domain.ports.out.InventoryBatchRepositoryPort;
import com.jclinical.inventory.domain.ports.out.InventoryMovementRepositoryPort;
import com.jclinical.inventory.domain.ports.out.MaterialRepositoryPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InventoryMovementServiceTest {

    @Mock private MaterialRepositoryPort materialRepository;
    @Mock private InventoryMovementRepositoryPort movementRepository;
    @Mock private InventoryBatchRepositoryPort batchRepository;
    @Mock private DomainEventPublisherPort eventPublisher;
    @Mock private StaffPermissionCheckerPort permissionChecker;

    private InventoryMovementService service;

    private final UUID clinicId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final UUID materialId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        service = new InventoryMovementService(materialRepository, movementRepository, batchRepository,
                eventPublisher, permissionChecker);
    }

    // ---------- helpers ----------

    private void allow(StaffPermission permission) {
        when(permissionChecker.hasPermission(clinicId, userId, permission)).thenReturn(true);
    }

    private Material material() {
        return Material.builder().id(materialId).clinicId(clinicId).name("Gasa").active(true)
                .currentStock(new BigDecimal("100")).reservedQuantity(BigDecimal.ZERO)
                .unitCost(new BigDecimal("10")).presentationName("Caja")
                .quantityPerPresentation(new BigDecimal("10")).build();
    }

    private void givenMaterial(Material material) {
        when(materialRepository.findByIdAndClinicIdForUpdate(materialId, clinicId)).thenReturn(Optional.of(material));
    }

    private void givenSaves() {
        when(movementRepository.save(any(InventoryMovement.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    private RegisterMovementCommand command(MovementType type, String quantity) {
        return new RegisterMovementCommand(type, quantity == null ? null : new BigDecimal(quantity),
                null, null, "nota", null, null, null);
    }

    private InventoryBatch batch(String remaining, String cost) {
        return InventoryBatch.builder().id(UUID.randomUUID()).clinicId(clinicId).materialId(materialId)
                .remainingQuantity(remaining == null ? null : new BigDecimal(remaining))
                .unitCostAtEntry(cost == null ? null : new BigDecimal(cost)).build();
    }

    private void assertDecimal(String expected, BigDecimal actual) {
        assertEquals(0, new BigDecimal(expected).compareTo(actual), "esperado " + expected + " pero fue " + actual);
    }

    // ---------- permisos ----------

    @Test
    void writeOperationsRejectUnauthenticatedUser() {
        assertThrows(ClinicAccessDeniedException.class, () -> service.registerPurchaseEntry(
                null, clinicId, materialId, command(MovementType.PURCHASE_ENTRY, "5")));
        assertThrows(ClinicAccessDeniedException.class, () -> service.registerAdjustment(
                null, clinicId, materialId, command(MovementType.ADJUSTMENT_IN, "5")));
        assertThrows(ClinicAccessDeniedException.class, () -> service.registerSaleExit(
                null, clinicId, materialId, command(MovementType.SALE_EXIT, "5")));
        assertThrows(ClinicAccessDeniedException.class,
                () -> service.registerExpiredBatchWastes(null, clinicId, null));

        verifyNoInteractions(materialRepository, movementRepository, batchRepository, permissionChecker);
    }

    @Test
    void writeOperationsRejectUserWithoutPermission() {
        when(permissionChecker.hasPermission(clinicId, userId, StaffPermission.MANAGE_INVENTORY_MOVEMENTS)).thenReturn(false);
        when(permissionChecker.hasPermission(clinicId, userId, StaffPermission.MANAGE_INVENTORY_LOTS)).thenReturn(false);

        assertThrows(ClinicAccessDeniedException.class, () -> service.registerPurchaseEntry(
                userId, clinicId, materialId, command(MovementType.PURCHASE_ENTRY, "5")));
        assertThrows(ClinicAccessDeniedException.class, () -> service.registerAdjustment(
                userId, clinicId, materialId, command(MovementType.ADJUSTMENT_IN, "5")));
        assertThrows(ClinicAccessDeniedException.class, () -> service.registerSaleExit(
                userId, clinicId, materialId, command(MovementType.SALE_EXIT, "5")));
        assertThrows(ClinicAccessDeniedException.class,
                () -> service.registerExpiredBatchWastes(userId, clinicId, null));

        verifyNoInteractions(materialRepository, movementRepository, batchRepository);
    }

    @Test
    void readOperationsRequireViewInventoryPermission() {
        when(permissionChecker.hasPermission(clinicId, userId, StaffPermission.VIEW_INVENTORY)).thenReturn(false);

        assertThrows(ClinicAccessDeniedException.class,
                () -> service.listMovementsByMaterial(userId, clinicId, materialId, 0, 10));
        assertThrows(ClinicAccessDeniedException.class, () -> service.listMovementsByClinic(userId, clinicId, 0, 10));
        assertThrows(ClinicAccessDeniedException.class, () -> service.listBatchesByMaterial(userId, clinicId, materialId));

        verifyNoInteractions(movementRepository, batchRepository);
    }

    // ---------- entrada por compra ----------

    @Test
    void purchaseEntryRejectsOtherMovementTypes() {
        allow(StaffPermission.MANAGE_INVENTORY_MOVEMENTS);

        assertThrows(IllegalArgumentException.class, () -> service.registerPurchaseEntry(
                userId, clinicId, materialId, command(MovementType.SALE_EXIT, "5")));
    }

    @Test
    void purchaseEntryIncreasesStockAndRecordsMovement() {
        allow(StaffPermission.MANAGE_INVENTORY_MOVEMENTS);
        Material material = material();
        givenMaterial(material);
        givenSaves();

        InventoryMovement movement = service.registerPurchaseEntry(
                userId, clinicId, materialId, command(MovementType.PURCHASE_ENTRY, "25"));

        assertDecimal("125", material.getCurrentStock());
        assertEquals(MovementType.PURCHASE_ENTRY, movement.getType());
        assertDecimal("25", movement.getQuantity());
        assertDecimal("10", movement.getUnitCostAtMovement());
        assertNull(movement.getBatchId());
        assertEquals("nota", movement.getNotes());
        assertNotNull(movement.getMovementDate());
        verify(materialRepository).save(material);
    }

    @Test
    void purchaseEntryByPresentationConvertsToBaseUnits() {
        allow(StaffPermission.MANAGE_INVENTORY_MOVEMENTS);
        Material material = material();
        givenMaterial(material);
        givenSaves();

        InventoryMovement movement = service.registerPurchaseEntry(userId, clinicId, materialId,
                new RegisterMovementCommand(MovementType.PURCHASE_ENTRY, null, new BigDecimal("3"),
                        null, null, null, null, null));

        assertDecimal("30", movement.getQuantity());
        assertDecimal("3", movement.getPresentationQuantity());
        assertEquals("Caja", movement.getPresentationNameAtMovement());
        assertDecimal("10", movement.getQuantityPerPresentationAtMovement());
        assertDecimal("130", material.getCurrentStock());
    }

    @Test
    void purchaseEntryRequiresExactlyOneQuantityKind() {
        allow(StaffPermission.MANAGE_INVENTORY_MOVEMENTS);
        givenMaterial(material());

        assertThrows(IllegalArgumentException.class, () -> service.registerPurchaseEntry(userId, clinicId, materialId,
                new RegisterMovementCommand(MovementType.PURCHASE_ENTRY, new BigDecimal("1"), new BigDecimal("1"),
                        null, null, null, null, null)));
        assertThrows(IllegalArgumentException.class, () -> service.registerPurchaseEntry(userId, clinicId, materialId,
                new RegisterMovementCommand(MovementType.PURCHASE_ENTRY, null, null,
                        null, null, null, null, null)));

        verify(movementRepository, never()).save(any());
    }

    @Test
    void purchaseEntryRejectsNonPositiveQuantities() {
        allow(StaffPermission.MANAGE_INVENTORY_MOVEMENTS);
        givenMaterial(material());

        assertThrows(IllegalArgumentException.class, () -> service.registerPurchaseEntry(
                userId, clinicId, materialId, command(MovementType.PURCHASE_ENTRY, "0")));
        assertThrows(IllegalArgumentException.class, () -> service.registerPurchaseEntry(userId, clinicId, materialId,
                new RegisterMovementCommand(MovementType.PURCHASE_ENTRY, null, new BigDecimal("-1"),
                        null, null, null, null, null)));
    }

    @Test
    void presentationQuantityRequiresConfiguredContent() {
        allow(StaffPermission.MANAGE_INVENTORY_MOVEMENTS);
        Material material = material();
        material.setQuantityPerPresentation(null);
        givenMaterial(material);

        assertThrows(IllegalStateException.class, () -> service.registerPurchaseEntry(userId, clinicId, materialId,
                new RegisterMovementCommand(MovementType.PURCHASE_ENTRY, null, new BigDecimal("2"),
                        null, null, null, null, null)));
    }

    @Test
    void movementsRequireAnExistingActiveMaterial() {
        allow(StaffPermission.MANAGE_INVENTORY_MOVEMENTS);
        when(materialRepository.findByIdAndClinicIdForUpdate(materialId, clinicId))
                .thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class, () -> service.registerPurchaseEntry(
                userId, clinicId, materialId, command(MovementType.PURCHASE_ENTRY, "5")));

        Material inactive = material();
        inactive.setActive(false);
        when(materialRepository.findByIdAndClinicIdForUpdate(materialId, clinicId)).thenReturn(Optional.of(inactive));
        assertThrows(IllegalStateException.class, () -> service.registerPurchaseEntry(
                userId, clinicId, materialId, command(MovementType.PURCHASE_ENTRY, "5")));
    }

    @Test
    void purchaseEntryCreatesBatchWhenMaterialTracksBatches() {
        allow(StaffPermission.MANAGE_INVENTORY_MOVEMENTS);
        Material material = material();
        material.setTracksBatches(true);
        givenMaterial(material);
        givenSaves();
        when(batchRepository.save(any(InventoryBatch.class))).thenAnswer(inv -> inv.getArgument(0));
        LocalDate expiry = LocalDate.of(2027, 1, 31);

        InventoryMovement movement = service.registerPurchaseEntry(userId, clinicId, materialId,
                new RegisterMovementCommand(MovementType.PURCHASE_ENTRY, new BigDecimal("40"), null,
                        null, null, "  L-77  ", expiry, null));

        ArgumentCaptor<InventoryBatch> captor = ArgumentCaptor.forClass(InventoryBatch.class);
        verify(batchRepository).save(captor.capture());
        InventoryBatch created = captor.getValue();
        assertEquals("L-77", created.getLotNumber());
        assertEquals(expiry, created.getExpirationDate());
        assertDecimal("40", created.getInitialQuantity());
        assertDecimal("40", created.getRemainingQuantity());
        assertDecimal("10", created.getUnitCostAtEntry());
        assertEquals(created.getId(), movement.getBatchId());
    }

    @Test
    void blankLotNumberIsRejectedForBatchTrackedMaterial() {
        allow(StaffPermission.MANAGE_INVENTORY_MOVEMENTS);
        Material material = material();
        material.setTracksBatches(true);
        givenMaterial(material);
        when(batchRepository.save(any(InventoryBatch.class))).thenAnswer(inv -> inv.getArgument(0));

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> service.registerPurchaseEntry(userId, clinicId, materialId,
                        new RegisterMovementCommand(MovementType.PURCHASE_ENTRY, new BigDecimal("1"), null,
                                null, null, "   ", LocalDate.now().plusDays(1), null)));

        assertEquals("El lote es obligatorio para Gasa.", exception.getMessage());
        verify(movementRepository, never()).save(any());
    }

    @Test
    void purchaseEntryRequiresLotForBatchTrackedMaterials() {
        allow(StaffPermission.MANAGE_INVENTORY_MOVEMENTS);
        Material material = material();
        material.setTracksBatches(true);
        givenMaterial(material);
        when(batchRepository.save(any(InventoryBatch.class))).thenAnswer(inv -> inv.getArgument(0));
        LocalDate expirationDate = LocalDate.now().plusDays(30);

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> service.registerPurchaseEntry(userId, clinicId, materialId,
                        new RegisterMovementCommand(MovementType.PURCHASE_ENTRY, BigDecimal.ONE, null,
                                null, null, null, expirationDate, null)));
        assertEquals("El lote es obligatorio para Gasa.", exception.getMessage());
        verify(movementRepository, never()).save(any());
    }

    @Test
    void purchaseEntryRequiresExpirationForBatchTrackedMaterials() {
        allow(StaffPermission.MANAGE_INVENTORY_MOVEMENTS);
        Material material = material();
        material.setTracksBatches(true);
        givenMaterial(material);
        when(batchRepository.save(any(InventoryBatch.class))).thenAnswer(inv -> inv.getArgument(0));

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> service.registerPurchaseEntry(userId, clinicId, materialId,
                        new RegisterMovementCommand(MovementType.PURCHASE_ENTRY, BigDecimal.ONE, null,
                                null, null, "L-1", null, null)));
        assertEquals("La caducidad es obligatoria para Gasa.", exception.getMessage());
        verify(movementRepository, never()).save(any());
    }

    @Test
    void adjustmentInRequiresLotForBatchTrackedMaterials() {
        allow(StaffPermission.MANAGE_INVENTORY_MOVEMENTS);
        Material material = material();
        material.setTracksBatches(true);
        givenMaterial(material);
        when(batchRepository.save(any(InventoryBatch.class))).thenAnswer(inv -> inv.getArgument(0));
        LocalDate expirationDate = LocalDate.now().plusDays(30);

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> service.registerAdjustment(userId, clinicId, materialId,
                        new RegisterMovementCommand(MovementType.ADJUSTMENT_IN, BigDecimal.ONE, null,
                                null, null, null, expirationDate, null)));
        assertEquals("El lote es obligatorio para Gasa.", exception.getMessage());
        verify(movementRepository, never()).save(any());
    }

    @Test
    void adjustmentInRequiresExpirationForBatchTrackedMaterials() {
        allow(StaffPermission.MANAGE_INVENTORY_MOVEMENTS);
        Material material = material();
        material.setTracksBatches(true);
        givenMaterial(material);
        when(batchRepository.save(any(InventoryBatch.class))).thenAnswer(inv -> inv.getArgument(0));

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> service.registerAdjustment(userId, clinicId, materialId,
                        new RegisterMovementCommand(MovementType.ADJUSTMENT_IN, BigDecimal.ONE, null,
                                null, null, "L-1", null, null)));
        assertEquals("La caducidad es obligatoria para Gasa.", exception.getMessage());
        verify(movementRepository, never()).save(any());
    }

    @Test
    void batchTrackedStockIncreaseRejectsExpirationInThePast() {
        allow(StaffPermission.MANAGE_INVENTORY_MOVEMENTS);

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> service.registerPurchaseEntry(userId, clinicId, materialId,
                        new RegisterMovementCommand(MovementType.PURCHASE_ENTRY, BigDecimal.ONE, null,
                                null, null, "L-1", LocalDate.now().minusDays(1), null)));

        assertEquals("La fecha de caducidad no puede ser anterior al movimiento ni a hoy.", exception.getMessage());
        verify(movementRepository, never()).save(any());
    }

    // ---------- recepcion de orden de compra ----------

    @Test
    void purchaseReceiptRequiresPurchaseOrder() {
        assertThrows(IllegalArgumentException.class, () -> service.registerPurchaseReceipt(
                clinicId, materialId, new BigDecimal("10"), null, new BigDecimal("5"), null, null, null, null));

        verifyNoInteractions(materialRepository);
    }

    @Test
    void purchaseReceiptUpdatesWeightedAverageCostAndLinksTheOrder() {
        Material material = material();
        givenMaterial(material);
        givenSaves();
        UUID orderId = UUID.randomUUID();

        InventoryMovement movement = service.registerPurchaseReceipt(clinicId, materialId, new BigDecimal("100"),
                LocalDateTime.of(2026, 3, 1, 9, 0), new BigDecimal("20"), null, null, orderId, "Recepcion");

        assertDecimal("200", material.getCurrentStock());
        assertDecimal("15", material.getUnitCost());
        assertDecimal("20", movement.getUnitCostAtMovement());
        assertEquals("PURCHASE_ORDER", movement.getReferenceType());
        assertEquals(orderId, movement.getReferenceId());
        assertEquals(LocalDateTime.of(2026, 3, 1, 9, 0), movement.getMovementDate());
    }

    // ---------- ajustes ----------

    @Test
    void adjustmentRejectsNonAdjustmentTypes() {
        allow(StaffPermission.MANAGE_INVENTORY_MOVEMENTS);

        assertThrows(IllegalArgumentException.class, () -> service.registerAdjustment(
                userId, clinicId, materialId, command(MovementType.SALE_EXIT, "5")));
        assertThrows(IllegalArgumentException.class, () -> service.registerAdjustment(
                userId, clinicId, materialId, command(null, "5")));
    }

    @Test
    void adjustmentInIncreasesStockWithoutWasteEvent() {
        allow(StaffPermission.MANAGE_INVENTORY_MOVEMENTS);
        Material material = material();
        givenMaterial(material);
        givenSaves();

        service.registerAdjustment(userId, clinicId, materialId, command(MovementType.ADJUSTMENT_IN, "7"));

        assertDecimal("107", material.getCurrentStock());
        verifyNoInteractions(eventPublisher);
    }

    @Test
    void adjustmentOutDecreasesStockAndPublishesWasteEvent() {
        allow(StaffPermission.MANAGE_INVENTORY_MOVEMENTS);
        Material material = material();
        givenMaterial(material);
        givenSaves();
        when(materialRepository.findByIdAndClinicId(materialId, clinicId)).thenReturn(Optional.of(material));

        InventoryMovement movement = service.registerAdjustment(userId, clinicId, materialId,
                command(MovementType.ADJUSTMENT_OUT, "30"));

        assertDecimal("70", material.getCurrentStock());
        ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher).publish(eq(DomainEventRoutingKeys.SUPPLY_WASTED), captor.capture());
        MermaCaducidadEvent event = (MermaCaducidadEvent) captor.getValue();
        assertEquals(clinicId, event.clinicId());
        assertEquals(materialId, event.materialId());
        assertEquals("Gasa", event.materialName());
        assertEquals(movement.getId(), event.movementId());
        assertDecimal("30", event.quantity());
        assertDecimal("10", event.unitCostAtMovement());
    }

    @Test
    void adjustmentOutPublishesEventWithoutNameWhenMaterialCannotBeReloaded() {
        allow(StaffPermission.MANAGE_INVENTORY_MOVEMENTS);
        givenMaterial(material());
        givenSaves();
        when(materialRepository.findByIdAndClinicId(materialId, clinicId)).thenReturn(Optional.empty());

        service.registerAdjustment(userId, clinicId, materialId, command(MovementType.ADJUSTMENT_OUT, "1"));

        ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher).publish(eq(DomainEventRoutingKeys.SUPPLY_WASTED), captor.capture());
        assertNull(((MermaCaducidadEvent) captor.getValue()).materialName());
    }

    @Test
    void manualExitCannotConsumeStockReservedForAppointments() {
        allow(StaffPermission.MANAGE_INVENTORY_MOVEMENTS);
        Material material = material();
        material.setReservedQuantity(new BigDecimal("90"));
        givenMaterial(material);

        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> service.registerAdjustment(
                userId, clinicId, materialId, command(MovementType.ADJUSTMENT_OUT, "20")));

        assertTrue(ex.getMessage().contains("reservadas"));
        assertDecimal("100", material.getCurrentStock());
        verify(movementRepository, never()).save(any());
    }

    @Test
    void exitCannotTakeMoreThanTheCurrentStock() {
        allow(StaffPermission.MANAGE_INVENTORY_MOVEMENTS);
        givenMaterial(material());

        assertThrows(IllegalStateException.class, () -> service.registerAdjustment(
                userId, clinicId, materialId, command(MovementType.ADJUSTMENT_OUT, "101")));
    }

    // ---------- venta directa ----------

    @Test
    void saleExitRejectsOtherTypes() {
        allow(StaffPermission.MANAGE_INVENTORY_MOVEMENTS);

        assertThrows(IllegalArgumentException.class, () -> service.registerSaleExit(
                userId, clinicId, materialId, command(MovementType.ADJUSTMENT_OUT, "1")));
    }

    @Test
    void saleExitRequiresExistingMaterialEnabledForSale() {
        allow(StaffPermission.MANAGE_INVENTORY_MOVEMENTS);
        Material notForSale = material();
        notForSale.setSaleEnabled(false);
        when(materialRepository.findByIdAndClinicId(materialId, clinicId))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(notForSale));

        assertThrows(IllegalArgumentException.class, () -> service.registerSaleExit(
                userId, clinicId, materialId, command(MovementType.SALE_EXIT, "1")));
        assertThrows(IllegalStateException.class, () -> service.registerSaleExit(
                userId, clinicId, materialId, command(MovementType.SALE_EXIT, "1")));
    }

    @Test
    void saleExitDecreasesStockForSaleEnabledMaterial() {
        allow(StaffPermission.MANAGE_INVENTORY_MOVEMENTS);
        Material material = material();
        material.setSaleEnabled(true);
        when(materialRepository.findByIdAndClinicId(materialId, clinicId)).thenReturn(Optional.of(material));
        givenMaterial(material);
        givenSaves();

        InventoryMovement movement = service.registerSaleExit(userId, clinicId, materialId,
                command(MovementType.SALE_EXIT, "4"));

        assertDecimal("96", material.getCurrentStock());
        assertEquals(MovementType.SALE_EXIT, movement.getType());
        assertNull(movement.getBatchId());
    }

    // ---------- salida por uso ----------

    @Test
    void usageExitRequiresOriginReference() {
        assertThrows(IllegalArgumentException.class, () -> service.registerUsageExit(clinicId, materialId,
                new RegisterUsageExitCommand(new BigDecimal("1"), null, null, UUID.randomUUID(), null, null)));
        assertThrows(IllegalArgumentException.class, () -> service.registerUsageExit(clinicId, materialId,
                new RegisterUsageExitCommand(new BigDecimal("1"), null, "  ", UUID.randomUUID(), null, null)));
        assertThrows(IllegalArgumentException.class, () -> service.registerUsageExit(clinicId, materialId,
                new RegisterUsageExitCommand(new BigDecimal("1"), null, "VISIT", null, null, null)));

        verifyNoInteractions(movementRepository, materialRepository);
    }

    @Test
    void usageExitIsIdempotentForTheSameReference() {
        UUID visitId = UUID.randomUUID();
        InventoryMovement existing = InventoryMovement.builder().id(UUID.randomUUID()).build();
        when(movementRepository.findByReferenceAndMaterial(MovementType.USAGE_EXIT, "VISIT", visitId, materialId))
                .thenReturn(Optional.of(existing));

        InventoryMovement result = service.registerUsageExit(clinicId, materialId,
                new RegisterUsageExitCommand(new BigDecimal("1"), null, "VISIT", visitId, null, null));

        assertSame(existing, result);
        verifyNoInteractions(materialRepository);
        verify(movementRepository, never()).save(any());
    }

    @Test
    void usageExitMayConsumeReservedStock() {
        UUID visitId = UUID.randomUUID();
        Material material = material();
        material.setCurrentStock(new BigDecimal("5"));
        material.setReservedQuantity(new BigDecimal("5"));
        when(movementRepository.findByReferenceAndMaterial(MovementType.USAGE_EXIT, "VISIT", visitId, materialId))
                .thenReturn(Optional.empty());
        givenMaterial(material);
        givenSaves();

        InventoryMovement movement = service.registerUsageExit(clinicId, materialId,
                new RegisterUsageExitCommand(new BigDecimal("5"), null, "VISIT", visitId, "uso", null));

        assertDecimal("0", material.getCurrentStock());
        assertEquals("VISIT", movement.getReferenceType());
        assertEquals(visitId, movement.getReferenceId());
    }

    // ---------- consumo de lotes ----------

    private RegisterUsageExitCommand usage(String quantity, UUID batchId) {
        return new RegisterUsageExitCommand(new BigDecimal(quantity), null, "VISIT", UUID.randomUUID(), null, batchId);
    }

    private Material batchTrackedMaterial() {
        Material material = material();
        material.setTracksBatches(true);
        when(movementRepository.findByReferenceAndMaterial(eq(MovementType.USAGE_EXIT), eq("VISIT"), any(), eq(materialId)))
                .thenReturn(Optional.empty());
        givenMaterial(material);
        return material;
    }

    @Test
    void usageExitWithExplicitBatchConsumesThatBatchAndUsesItsCost() {
        batchTrackedMaterial();
        givenSaves();
        InventoryBatch selected = batch("10", "8");
        UUID batchId = selected.getId();
        when(batchRepository.findByIdAndClinicIdForUpdate(batchId, clinicId)).thenReturn(Optional.of(selected));

        InventoryMovement movement = service.registerUsageExit(clinicId, materialId, usage("4", batchId));

        assertDecimal("6", selected.getRemainingQuantity());
        assertEquals(batchId, movement.getBatchId());
        assertDecimal("8", movement.getUnitCostAtMovement());
        verify(batchRepository).save(selected);
    }

    @Test
    void usageExitWithUnknownBatchFails() {
        batchTrackedMaterial();
        UUID batchId = UUID.randomUUID();
        when(batchRepository.findByIdAndClinicIdForUpdate(batchId, clinicId)).thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class, () -> service.registerUsageExit(clinicId, materialId, usage("1", batchId)));
    }

    @Test
    void usageExitWithBatchOfAnotherMaterialFails() {
        batchTrackedMaterial();
        InventoryBatch foreign = batch("10", "8");
        foreign.setMaterialId(UUID.randomUUID());
        when(batchRepository.findByIdAndClinicIdForUpdate(foreign.getId(), clinicId)).thenReturn(Optional.of(foreign));

        assertThrows(IllegalArgumentException.class,
                () -> service.registerUsageExit(clinicId, materialId, usage("1", foreign.getId())));
        assertDecimal("10", foreign.getRemainingQuantity());
    }

    @Test
    void usageExitWithExplicitBatchFailsWhenBatchHasNotEnough() {
        batchTrackedMaterial();
        InventoryBatch small = batch("2", "8");
        when(batchRepository.findByIdAndClinicIdForUpdate(small.getId(), clinicId)).thenReturn(Optional.of(small));

        assertThrows(IllegalStateException.class,
                () -> service.registerUsageExit(clinicId, materialId, usage("5", small.getId())));
    }

    @Test
    void usageExitFallsBackToMaterialCostWhenBatchHasNoCost() {
        batchTrackedMaterial();
        givenSaves();
        InventoryBatch noCost = batch("10", null);
        when(batchRepository.findByIdAndClinicIdForUpdate(noCost.getId(), clinicId)).thenReturn(Optional.of(noCost));

        InventoryMovement movement = service.registerUsageExit(clinicId, materialId, usage("1", noCost.getId()));

        assertDecimal("10", movement.getUnitCostAtMovement());
    }

    @Test
    void usageExitWithoutBatchConsumesOldestBatchesAndWeightsTheCost() {
        batchTrackedMaterial();
        givenSaves();
        InventoryBatch first = batch("3", "10");
        InventoryBatch second = batch("5", "20");
        InventoryBatch untouched = batch("9", "99");
        when(batchRepository.findAvailableForConsumptionForUpdate(materialId, clinicId))
                .thenReturn(List.of(first, second, untouched));

        InventoryMovement movement = service.registerUsageExit(clinicId, materialId, usage("6", null));

        assertDecimal("0", first.getRemainingQuantity());
        assertDecimal("2", second.getRemainingQuantity());
        assertDecimal("9", untouched.getRemainingQuantity());
        assertNull(movement.getBatchId());
        assertDecimal("15", movement.getUnitCostAtMovement());
    }

    @Test
    void usageExitCoveredByASingleBatchRecordsItsId() {
        batchTrackedMaterial();
        givenSaves();
        InventoryBatch only = batch("10", "12");
        when(batchRepository.findAvailableForConsumptionForUpdate(materialId, clinicId)).thenReturn(List.of(only));

        InventoryMovement movement = service.registerUsageExit(clinicId, materialId, usage("4", null));

        assertEquals(only.getId(), movement.getBatchId());
        assertDecimal("12", movement.getUnitCostAtMovement());
    }

    @Test
    void usageExitSkipsEmptyBatchesAndFailsWhenBatchesCannotCoverTheQuantity() {
        batchTrackedMaterial();
        InventoryBatch empty = batch("0", "10");
        InventoryBatch nullQuantity = batch(null, "10");
        InventoryBatch small = batch("2", "10");
        when(batchRepository.findAvailableForConsumptionForUpdate(materialId, clinicId))
                .thenReturn(List.of(empty, nullQuantity, small));

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> service.registerUsageExit(clinicId, materialId, usage("5", null)));

        assertTrue(ex.getMessage().contains("por lotes"));
    }

    // ---------- consultas ----------

    @Test
    void listMovementsByMaterialValidatesPagination() {
        allow(StaffPermission.VIEW_INVENTORY);

        assertThrows(IllegalArgumentException.class,
                () -> service.listMovementsByMaterial(userId, clinicId, materialId, -1, 10));
        assertThrows(IllegalArgumentException.class,
                () -> service.listMovementsByMaterial(userId, clinicId, materialId, 0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> service.listMovementsByMaterial(userId, clinicId, materialId, 0, 101));

        verifyNoInteractions(movementRepository);
    }

    @Test
    void listMovementsByMaterialRequiresExistingMaterial() {
        allow(StaffPermission.VIEW_INVENTORY);
        when(materialRepository.findByIdAndClinicId(materialId, clinicId)).thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class,
                () -> service.listMovementsByMaterial(userId, clinicId, materialId, 0, 10));
    }

    @Test
    void listMovementsByMaterialReturnsRepositoryPage() {
        allow(StaffPermission.VIEW_INVENTORY);
        when(materialRepository.findByIdAndClinicId(materialId, clinicId)).thenReturn(Optional.of(material()));
        List<InventoryMovement> page = List.of(InventoryMovement.builder().id(UUID.randomUUID()).build());
        when(movementRepository.findByMaterialIdAndClinicId(materialId, clinicId, 2, 50)).thenReturn(page);

        assertSame(page, service.listMovementsByMaterial(userId, clinicId, materialId, 2, 50));
    }

    @Test
    void listMovementsByClinicValidatesPaginationAndReturnsPage() {
        allow(StaffPermission.VIEW_INVENTORY);
        List<InventoryMovement> page = List.of(InventoryMovement.builder().id(UUID.randomUUID()).build());
        when(movementRepository.findByClinicId(clinicId, 0, 200)).thenReturn(page);

        assertThrows(IllegalArgumentException.class, () -> service.listMovementsByClinic(userId, clinicId, -1, 10));
        assertThrows(IllegalArgumentException.class, () -> service.listMovementsByClinic(userId, clinicId, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> service.listMovementsByClinic(userId, clinicId, 0, 201));
        assertSame(page, service.listMovementsByClinic(userId, clinicId, 0, 200));
    }

    @Test
    void listBatchesRequiresExistingMaterialAndReturnsBatches() {
        allow(StaffPermission.VIEW_INVENTORY);
        when(materialRepository.findByIdAndClinicId(materialId, clinicId))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(material()));
        List<InventoryBatch> batches = List.of(batch("1", "1"));
        when(batchRepository.findByMaterialIdAndClinicId(materialId, clinicId)).thenReturn(batches);

        assertThrows(IllegalArgumentException.class, () -> service.listBatchesByMaterial(userId, clinicId, materialId));
        assertSame(batches, service.listBatchesByMaterial(userId, clinicId, materialId));
    }

    // ---------- mermas por caducidad ----------

    @Test
    void expiredWastesWritesOffEachBatchWithRemainingStock() {
        allow(StaffPermission.MANAGE_INVENTORY_LOTS);
        Material material = material();
        material.setTracksBatches(true);
        givenMaterial(material);
        givenSaves();
        when(materialRepository.findByIdAndClinicId(materialId, clinicId)).thenReturn(Optional.of(material));
        InventoryBatch withLot = batch("6", "5");
        withLot.setLotNumber("L-1");
        InventoryBatch empty = batch("0", "5");
        InventoryBatch nullQuantity = batch(null, "5");
        LocalDate cutoff = LocalDate.of(2026, 6, 1);
        when(batchRepository.findExpiredWithRemainingForUpdate(clinicId, cutoff))
                .thenReturn(List.of(withLot, empty, nullQuantity));
        when(batchRepository.findByIdAndClinicIdForUpdate(withLot.getId(), clinicId)).thenReturn(Optional.of(withLot));

        List<InventoryMovement> movements = service.registerExpiredBatchWastes(userId, clinicId, cutoff);

        assertEquals(1, movements.size());
        InventoryMovement movement = movements.get(0);
        assertEquals(MovementType.ADJUSTMENT_OUT, movement.getType());
        assertDecimal("6", movement.getQuantity());
        assertEquals("Merma por caducidad - lote L-1", movement.getNotes());
        assertEquals(withLot.getId(), movement.getBatchId());
        assertDecimal("0", withLot.getRemainingQuantity());
        assertDecimal("94", material.getCurrentStock());
        verify(eventPublisher).publish(eq(DomainEventRoutingKeys.SUPPLY_WASTED), any(MermaCaducidadEvent.class));
    }

    @Test
    void expiredWastesLabelsBatchesWithoutLotNumberAndDefaultsToToday() {
        allow(StaffPermission.MANAGE_INVENTORY_LOTS);
        Material material = material();
        givenMaterial(material);
        givenSaves();
        when(materialRepository.findByIdAndClinicId(materialId, clinicId)).thenReturn(Optional.of(material));
        when(batchRepository.findExpiredWithRemainingForUpdate(eq(clinicId), any(LocalDate.class)))
                .thenReturn(List.of(batch("2", "5")));

        List<InventoryMovement> movements = service.registerExpiredBatchWastes(userId, clinicId, null);

        assertEquals("Merma por caducidad - lote sin folio", movements.get(0).getNotes());
        ArgumentCaptor<LocalDate> captor = ArgumentCaptor.forClass(LocalDate.class);
        verify(batchRepository).findExpiredWithRemainingForUpdate(eq(clinicId), captor.capture());
        assertEquals(LocalDate.now(), captor.getValue());
    }

    @Test
    void expiredWastesReturnsEmptyListWhenNothingExpired() {
        allow(StaffPermission.MANAGE_INVENTORY_LOTS);
        when(batchRepository.findExpiredWithRemainingForUpdate(eq(clinicId), any(LocalDate.class))).thenReturn(List.of());

        assertTrue(service.registerExpiredBatchWastes(userId, clinicId, LocalDate.of(2026, 1, 1)).isEmpty());
        verifyNoInteractions(eventPublisher);
    }
}
