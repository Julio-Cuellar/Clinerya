package com.jclinical.inventory.infra.adapters.in.web;

import com.jclinical.inventory.domain.model.InventoryBatch;
import com.jclinical.inventory.domain.model.InventoryMovement;
import com.jclinical.inventory.domain.model.Material;
import com.jclinical.inventory.domain.model.MaterialReservationDetail;
import com.jclinical.inventory.domain.model.MaterialReservationStatus;
import com.jclinical.inventory.domain.model.MovementType;
import com.jclinical.inventory.domain.ports.in.ManageInventoryMovementUseCase;
import com.jclinical.inventory.domain.ports.in.ManageMaterialReservationUseCase;
import com.jclinical.inventory.domain.ports.in.ManageMaterialUseCase;
import com.jclinical.inventory.infra.adapters.in.web.dto.CreateMaterialRequest;
import com.jclinical.inventory.infra.adapters.in.web.dto.RegisterInventoryMovementRequest;
import com.jclinical.inventory.infra.adapters.in.web.dto.UpdateMaterialRequest;
import com.jclinical.users.infra.security.CurrentUserResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InventoryReadAndMaterialControllersTest {
    private final UUID userId = UUID.randomUUID();
    private final UUID clinicId = UUID.randomUUID();
    private final UUID materialId = UUID.randomUUID();
    private final UUID missingMaterialId = UUID.randomUUID();

    @Mock CurrentUserResolver currentUserResolver;
    @Mock ManageMaterialUseCase materialUseCase;
    @Mock ManageInventoryMovementUseCase movementUseCase;
    @Mock ManageMaterialReservationUseCase reservationUseCase;

    private MaterialController materialController;
    private InventoryMovementController movementController;
    private InventoryLedgerController ledgerController;
    private ExpiredBatchWasteController expiredBatchWasteController;
    private MaterialReservationController reservationController;

    @BeforeEach
    void setUp() {
        when(currentUserResolver.getCurrentUserId()).thenReturn(userId);
        materialController = new MaterialController(materialUseCase, currentUserResolver);
        movementController = new InventoryMovementController(movementUseCase, currentUserResolver);
        ledgerController = new InventoryLedgerController(movementUseCase, materialUseCase, currentUserResolver);
        expiredBatchWasteController = new ExpiredBatchWasteController(movementUseCase, currentUserResolver);
        reservationController = new MaterialReservationController(reservationUseCase, currentUserResolver);
    }

    @Test
    void materialControllerCreatesListsFindsUpdatesAndDeactivatesMaterials() {
        Material material = material();
        when(materialUseCase.createMaterial(any(), any(), any())).thenReturn(material);
        when(materialUseCase.getMaterialsByClinic(userId, clinicId, false)).thenReturn(List.of(material));
        when(materialUseCase.getMaterial(materialId, clinicId)).thenReturn(Optional.of(material));
        when(materialUseCase.getMaterial(missingMaterialId, clinicId)).thenReturn(Optional.empty());
        when(materialUseCase.updateMaterial(any(), any(), any(), any())).thenReturn(material);

        var created = materialController.createMaterial(clinicId, new CreateMaterialRequest(
                "Guantes", "consumible", "G-1", "Marca", "Látex", "pieza", "caja", bd("10"),
                bd("20"), bd("5"), true, bd("30"), false));
        var listed = materialController.getMaterials(clinicId, false);
        var found = materialController.getMaterial(clinicId, materialId);
        var missing = materialController.getMaterial(clinicId, missingMaterialId);
        var updated = materialController.updateMaterial(clinicId, materialId, new UpdateMaterialRequest(
                "Guantes nuevos", "consumible", "G-2", "Marca", "Látex", "pieza", "caja", bd("10"),
                bd("20"), bd("5"), true, bd("30"), false, true));
        var deleted = materialController.deactivateMaterial(clinicId, materialId);

        assertEquals(HttpStatus.CREATED, created.getStatusCode());
        assertEquals("Guantes", created.getBody().name());
        assertEquals(1, listed.getBody().size());
        assertEquals("Guantes", found.getBody().name());
        assertEquals(HttpStatus.NOT_FOUND, missing.getStatusCode());
        assertEquals(HttpStatus.OK, updated.getStatusCode());
        assertEquals(HttpStatus.NO_CONTENT, deleted.getStatusCode());
        verify(materialUseCase).deactivateMaterial(userId, materialId, clinicId);
    }

    @Test
    void inventoryMovementRoutesEachAllowedTypeAndRejectsVisitUsage() {
        InventoryMovement movement = InventoryMovement.builder().id(UUID.randomUUID()).clinicId(clinicId)
                .materialId(materialId).type(MovementType.PURCHASE_ENTRY).quantity(bd("2")).build();
        when(movementUseCase.registerPurchaseEntry(any(), any(), any(), any())).thenReturn(movement);
        when(movementUseCase.registerAdjustment(any(), any(), any(), any())).thenReturn(movement);
        when(movementUseCase.registerSaleExit(any(), any(), any(), any())).thenReturn(movement);
        var request = new RegisterInventoryMovementRequest(MovementType.PURCHASE_ENTRY, bd("2"), null,
                LocalDateTime.now(), "nota", "lote", LocalDate.now().plusDays(2), null);

        assertEquals(HttpStatus.CREATED, movementController.registerMovement(clinicId, materialId, request).getStatusCode());
        movementController.registerMovement(clinicId, materialId, withType(request, MovementType.ADJUSTMENT_IN));
        movementController.registerMovement(clinicId, materialId, withType(request, MovementType.ADJUSTMENT_OUT));
        movementController.registerMovement(clinicId, materialId, withType(request, MovementType.SALE_EXIT));
        assertThrows(IllegalArgumentException.class,
                () -> movementController.registerMovement(clinicId, materialId, withType(request, MovementType.USAGE_EXIT)));
        verify(movementUseCase).registerPurchaseEntry(any(), any(), any(), any());
        verify(movementUseCase, org.mockito.Mockito.times(2)).registerAdjustment(any(), any(), any(), any());
        verify(movementUseCase).registerSaleExit(any(), any(), any(), any());
    }

    @Test
    void movementListsMapMovementAndBatchResponses() {
        InventoryMovement movement = InventoryMovement.builder().id(UUID.randomUUID()).clinicId(clinicId)
                .materialId(materialId).type(MovementType.ADJUSTMENT_IN).quantity(bd("1")).build();
        InventoryBatch batch = InventoryBatch.builder().id(UUID.randomUUID()).materialId(materialId)
                .lotNumber("L-1").expirationDate(LocalDate.now().plusDays(5)).initialQuantity(bd("3"))
                .remainingQuantity(bd("2")).unitCostAtEntry(bd("1.5")).build();
        when(movementUseCase.listMovementsByMaterial(userId, clinicId, materialId, 2, 10)).thenReturn(List.of(movement));
        when(movementUseCase.listBatchesByMaterial(userId, clinicId, materialId)).thenReturn(List.of(batch));

        assertEquals(1, movementController.getMovements(clinicId, materialId, 2, 10).getBody().size());
        var batches = movementController.getBatches(clinicId, materialId);
        assertEquals("L-1", batches.getBody().get(0).lotNumber());
        assertEquals(bd("2"), batches.getBody().get(0).remainingQuantity());
    }

    @Test
    void ledgerResolvesMaterialNameAndUsesFallbackForDeletedMaterial() {
        InventoryMovement linked = InventoryMovement.builder().id(UUID.randomUUID()).materialId(materialId)
                .type(MovementType.PURCHASE_ENTRY).quantity(bd("4")).build();
        InventoryMovement orphan = InventoryMovement.builder().id(UUID.randomUUID()).materialId(UUID.randomUUID())
                .type(MovementType.SALE_EXIT).quantity(bd("1")).build();
        when(materialUseCase.getMaterialsByClinic(userId, clinicId, true)).thenReturn(List.of(material()));
        when(movementUseCase.listMovementsByClinic(userId, clinicId, 1, 5)).thenReturn(List.of(linked, orphan));

        var response = ledgerController.getClinicLedger(clinicId, 1, 5);

        assertEquals("Guantes", response.getBody().get(0).materialName());
        assertEquals("pieza", response.getBody().get(0).materialUnitOfMeasure());
        assertEquals("(material eliminado)", response.getBody().get(1).materialName());
        assertEquals("", response.getBody().get(1).materialUnitOfMeasure());
    }

    @Test
    void expiredWasteAndActiveReservationEndpointsReturnMappedItems() {
        InventoryMovement waste = InventoryMovement.builder().id(UUID.randomUUID()).clinicId(clinicId)
                .materialId(materialId).type(MovementType.ADJUSTMENT_OUT).quantity(bd("1")).build();
        when(movementUseCase.registerExpiredBatchWastes(userId, clinicId, LocalDate.of(2026, 1, 1))).thenReturn(List.of(waste));
        when(reservationUseCase.listActiveReservations(userId, clinicId)).thenReturn(List.of(
                new MaterialReservationDetail(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "Paciente",
                        "Limpieza", LocalDateTime.now(), materialId, "Guantes", "pieza", bd("2"), bd("10"),
                        bd("2"), bd("8"), MaterialReservationStatus.RESERVED, LocalDateTime.now())));

        assertEquals(1, expiredBatchWasteController.regularizeExpired(clinicId, LocalDate.of(2026, 1, 1)).getBody().size());
        var reservations = reservationController.listActiveReservations(clinicId);
        assertEquals("Paciente", reservations.getBody().get(0).patientName());
        assertEquals(MaterialReservationStatus.RESERVED, reservations.getBody().get(0).status());
        verify(movementUseCase).registerExpiredBatchWastes(userId, clinicId, LocalDate.of(2026, 1, 1));
    }

    private Material material() {
        return Material.builder().id(materialId).clinicId(clinicId).name("Guantes").category("consumible")
                .unitOfMeasure("pieza").presentationName("caja").quantityPerPresentation(bd("10"))
                .unitCost(bd("20")).currentStock(bd("8")).reservedQuantity(bd("2"))
                .minimumStock(bd("5")).saleEnabled(true).salePrice(bd("30")).active(true).build();
    }

    private RegisterInventoryMovementRequest withType(RegisterInventoryMovementRequest request, MovementType type) {
        return new RegisterInventoryMovementRequest(type, request.quantity(), request.presentationQuantity(),
                request.movementDate(), request.notes(), request.lotNumber(), request.expirationDate(), request.batchId());
    }

    private BigDecimal bd(String value) {
        return new BigDecimal(value);
    }
}
