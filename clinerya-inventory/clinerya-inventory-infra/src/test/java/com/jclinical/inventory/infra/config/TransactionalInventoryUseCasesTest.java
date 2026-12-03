package com.jclinical.inventory.infra.config;

import com.jclinical.inventory.domain.ports.in.ManageInventoryMovementUseCase;
import com.jclinical.inventory.domain.ports.in.ManageMaterialReservationUseCase;
import com.jclinical.inventory.domain.ports.in.ManagePurchasingUseCase;
import com.jclinical.inventory.domain.service.InventoryMovementService;
import com.jclinical.inventory.domain.service.MaterialReservationService;
import com.jclinical.inventory.domain.service.PurchasingService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class TransactionalInventoryUseCasesTest {
    @Mock InventoryMovementService movements;
    @Mock MaterialReservationService reservations;
    @Mock PurchasingService purchasing;

    @Test
    void transactionalMovementUseCaseDelegatesEveryOperation() {
        TransactionalInventoryMovementUseCase useCase = new TransactionalInventoryMovementUseCase(movements);
        UUID user = UUID.randomUUID(), clinic = UUID.randomUUID(), material = UUID.randomUUID();
        var command = new ManageInventoryMovementUseCase.RegisterMovementCommand(null, null, null, null, null, null, null, null);
        var usage = new ManageInventoryMovementUseCase.RegisterUsageExitCommand(null, null, null, null, null, null);

        useCase.registerPurchaseEntry(user, clinic, material, command);
        useCase.registerAdjustment(user, clinic, material, command);
        useCase.registerSaleExit(user, clinic, material, command);
        useCase.registerUsageExit(clinic, material, usage);
        useCase.listMovementsByMaterial(user, clinic, material, 1, 8);
        useCase.listMovementsByClinic(user, clinic, 2, 9);
        useCase.listBatchesByMaterial(user, clinic, material);
        LocalDate date = LocalDate.of(2026, 1, 2);
        useCase.registerExpiredBatchWastes(user, clinic, date);

        verify(movements).registerPurchaseEntry(user, clinic, material, command);
        verify(movements).registerAdjustment(user, clinic, material, command);
        verify(movements).registerSaleExit(user, clinic, material, command);
        verify(movements).registerUsageExit(clinic, material, usage);
        verify(movements).listMovementsByMaterial(user, clinic, material, 1, 8);
        verify(movements).listMovementsByClinic(user, clinic, 2, 9);
        verify(movements).listBatchesByMaterial(user, clinic, material);
        verify(movements).registerExpiredBatchWastes(user, clinic, date);
    }

    @Test
    void transactionalReservationUseCaseDelegatesCommandsAndQueries() {
        TransactionalMaterialReservationUseCase useCase = new TransactionalMaterialReservationUseCase(reservations);
        UUID clinic = UUID.randomUUID(), appointment = UUID.randomUUID(), user = UUID.randomUUID();
        List<ManageMaterialReservationUseCase.ReservationLineCommand> lines = List.of();

        useCase.reserveForAppointment(clinic, appointment, lines);
        useCase.releaseForAppointment(clinic, appointment);
        useCase.listActiveReservations(user, clinic);

        verify(reservations).reserveForAppointment(clinic, appointment, lines);
        verify(reservations).releaseForAppointment(clinic, appointment);
        verify(reservations).listActiveReservations(user, clinic);
    }

    @Test
    void transactionalPurchasingUseCaseDelegatesSupplierOrderAndReceiptOperations() {
        TransactionalPurchasingUseCase useCase = new TransactionalPurchasingUseCase(purchasing);
        UUID user = UUID.randomUUID(), clinic = UUID.randomUUID(), supplier = UUID.randomUUID();
        UUID material = UUID.randomUUID(), order = UUID.randomUUID();
        var createSupplier = new ManagePurchasingUseCase.CreateSupplierCommand(null, null, null, null, null, null);
        var updateSupplier = new ManagePurchasingUseCase.UpdateSupplierCommand(null, null, null, null, null, null, true);
        var addMaterial = new ManagePurchasingUseCase.AddSupplierMaterialCommand(material, null);
        var createOrder = new ManagePurchasingUseCase.CreatePurchaseOrderCommand(supplier, null, null, null, null, List.of());
        var receive = new ManagePurchasingUseCase.ReceivePurchaseOrderCommand(LocalDateTime.now(), null, List.of());

        useCase.createSupplier(user, clinic, createSupplier);
        useCase.updateSupplier(user, clinic, supplier, updateSupplier);
        useCase.listSuppliers(user, clinic);
        useCase.listSupplierMaterials(user, clinic, supplier);
        useCase.addSupplierMaterial(user, clinic, supplier, addMaterial);
        useCase.removeSupplierMaterial(user, clinic, supplier, material);
        useCase.createPurchaseOrder(user, clinic, createOrder);
        useCase.getPurchaseOrder(user, clinic, order);
        useCase.listPurchaseOrders(user, clinic);
        useCase.markPurchaseOrderOrdered(user, clinic, order);
        useCase.cancelPurchaseOrder(user, clinic, order);
        useCase.receivePurchaseOrder(user, clinic, order, receive);
        useCase.listReceipts(user, clinic, order);

        verify(purchasing).createSupplier(user, clinic, createSupplier);
        verify(purchasing).updateSupplier(user, clinic, supplier, updateSupplier);
        verify(purchasing).listSuppliers(user, clinic);
        verify(purchasing).listSupplierMaterials(user, clinic, supplier);
        verify(purchasing).addSupplierMaterial(user, clinic, supplier, addMaterial);
        verify(purchasing).removeSupplierMaterial(user, clinic, supplier, material);
        verify(purchasing).createPurchaseOrder(user, clinic, createOrder);
        verify(purchasing).getPurchaseOrder(user, clinic, order);
        verify(purchasing).listPurchaseOrders(user, clinic);
        verify(purchasing).markPurchaseOrderOrdered(user, clinic, order);
        verify(purchasing).cancelPurchaseOrder(user, clinic, order);
        verify(purchasing).receivePurchaseOrder(user, clinic, order, receive);
        verify(purchasing).listReceipts(user, clinic, order);
    }
}
