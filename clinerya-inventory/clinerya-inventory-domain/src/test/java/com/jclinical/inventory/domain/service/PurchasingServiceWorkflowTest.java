package com.jclinical.inventory.domain.service;

import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.core.events.PurchaseOrderCreatedEvent;
import com.jclinical.core.security.ClinicAccessDeniedException;
import com.jclinical.core.security.StaffPermissionCheckerPort;
import com.jclinical.inventory.domain.model.Material;
import com.jclinical.inventory.domain.model.PurchaseOrder;
import com.jclinical.inventory.domain.model.PurchaseOrderLine;
import com.jclinical.inventory.domain.model.PurchaseOrderStatus;
import com.jclinical.inventory.domain.model.Supplier;
import com.jclinical.inventory.domain.model.SupplierMaterial;
import com.jclinical.inventory.domain.ports.in.ManagePurchasingUseCase.AddSupplierMaterialCommand;
import com.jclinical.inventory.domain.ports.in.ManagePurchasingUseCase.CreatePurchaseOrderCommand;
import com.jclinical.inventory.domain.ports.in.ManagePurchasingUseCase.CreatePurchaseOrderLineCommand;
import com.jclinical.inventory.domain.ports.in.ManagePurchasingUseCase.CreateSupplierCommand;
import com.jclinical.inventory.domain.ports.in.ManagePurchasingUseCase.UpdateSupplierCommand;
import com.jclinical.inventory.domain.ports.out.MaterialRepositoryPort;
import com.jclinical.inventory.domain.ports.out.PurchaseOrderRepositoryPort;
import com.jclinical.inventory.domain.ports.out.PurchaseReceiptRepositoryPort;
import com.jclinical.inventory.domain.ports.out.SupplierMaterialRepositoryPort;
import com.jclinical.inventory.domain.ports.out.SupplierRepositoryPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PurchasingServiceWorkflowTest {
    @Mock SupplierRepositoryPort supplierRepository;
    @Mock SupplierMaterialRepositoryPort supplierMaterialRepository;
    @Mock PurchaseOrderRepositoryPort orderRepository;
    @Mock PurchaseReceiptRepositoryPort receiptRepository;
    @Mock MaterialRepositoryPort materialRepository;
    @Mock InventoryMovementService movementService;
    @Mock DomainEventPublisherPort eventPublisher;
    @Mock StaffPermissionCheckerPort permissionChecker;

    private PurchasingService service;
    private UUID clinicId;
    private UUID userId;
    private UUID supplierId;
    private UUID materialId;

    @BeforeEach
    void setUp() {
        service = new PurchasingService(supplierRepository, supplierMaterialRepository, orderRepository, receiptRepository,
                materialRepository, movementService, eventPublisher, permissionChecker);
        clinicId = UUID.randomUUID();
        userId = UUID.randomUUID();
        supplierId = UUID.randomUUID();
        materialId = UUID.randomUUID();
        when(permissionChecker.hasPermission(eq(clinicId), eq(userId), any())).thenReturn(true);
        when(supplierRepository.findByIdAndClinicId(supplierId, clinicId)).thenReturn(Optional.of(supplier(true)));
        when(materialRepository.findByIdAndClinicId(materialId, clinicId)).thenReturn(Optional.of(material(true, true)));
        when(supplierRepository.save(any())).thenAnswer(call -> call.getArgument(0));
        when(supplierMaterialRepository.save(any())).thenAnswer(call -> call.getArgument(0));
        when(orderRepository.save(any())).thenAnswer(call -> call.getArgument(0));
    }

    private Supplier supplier(boolean active) {
        return Supplier.builder().id(supplierId).clinicId(clinicId).name("Proveedor Dental").active(active).build();
    }

    private Material material(boolean active, boolean tracksBatches) {
        return Material.builder().id(materialId).clinicId(clinicId).name("Guantes").unitOfMeasure("caja")
                .unitCost(new BigDecimal("10.00")).currentStock(BigDecimal.ZERO).reservedQuantity(BigDecimal.ZERO)
                .tracksBatches(tracksBatches).active(active).build();
    }

    private CreatePurchaseOrderCommand orderCommand(UUID bankAccountId, List<CreatePurchaseOrderLineCommand> lines) {
        return new CreatePurchaseOrderCommand(supplierId, null, LocalDate.now().plusDays(4), " orden inicial ", bankAccountId, lines);
    }

    @Test
    void normalizesSupplierDataAndValidatesRequiredName() {
        Supplier created = service.createSupplier(userId, clinicId,
                new CreateSupplierCommand("  Dental Sur  ", "  Ana  ", " 555 ", " VENTAS@EXAMPLE.COM ", " RFC ", " nota "));
        assertEquals("Dental Sur", created.getName());
        assertEquals("Ana", created.getContactName());
        assertEquals("ventas@example.com", created.getEmail());
        assertEquals("RFC", created.getTaxId());
        assertTrue(created.isActive());
        verify(supplierRepository).save(created);

        assertThrows(IllegalArgumentException.class, () -> service.createSupplier(userId, clinicId,
                new CreateSupplierCommand("   ", null, null, null, null, null)));
        assertThrows(ClinicAccessDeniedException.class, () -> service.createSupplier(null, clinicId,
                new CreateSupplierCommand("Proveedor", null, null, null, null, null)));
    }

    @Test
    void updatesSupplierAndSupportsListingAndMaterialAssociations() {
        Supplier existing = supplier(true);
        when(supplierRepository.findByIdAndClinicId(supplierId, clinicId)).thenReturn(Optional.of(existing));
        Supplier updated = service.updateSupplier(userId, clinicId, supplierId,
                new UpdateSupplierCommand("Proveedor actualizado", null, null, "COMPRAS@EXAMPLE.COM", null, null, false));
        assertEquals("Proveedor actualizado", updated.getName());
        assertEquals("compras@example.com", updated.getEmail());
        assertTrue(!updated.isActive());
        when(supplierRepository.findByClinicId(clinicId)).thenReturn(List.of(existing));
        assertEquals(List.of(existing), service.listSuppliers(userId, clinicId));

        SupplierMaterial association = service.addSupplierMaterial(userId, clinicId, supplierId,
                new AddSupplierMaterialCommand(materialId, new BigDecimal("12.50")));
        assertEquals(new BigDecimal("12.50"), association.getSupplierUnitCost());
        assertEquals("Guantes", association.getMaterialName());
        when(supplierMaterialRepository.findBySupplierIdAndMaterialId(supplierId, materialId)).thenReturn(Optional.of(association));
        service.removeSupplierMaterial(userId, clinicId, supplierId, materialId);
        verify(supplierMaterialRepository, times(2)).save(association);
        assertTrue(!association.isActive());
    }

    @Test
    void rejectsInvalidSupplierMaterialAssociations() {
        assertThrows(IllegalArgumentException.class, () -> service.addSupplierMaterial(userId, clinicId, supplierId,
                new AddSupplierMaterialCommand(null, BigDecimal.ONE)));
        when(materialRepository.findByIdAndClinicId(materialId, clinicId)).thenReturn(Optional.of(material(false, false)));
        assertThrows(IllegalStateException.class, () -> service.addSupplierMaterial(userId, clinicId, supplierId,
                new AddSupplierMaterialCommand(materialId, BigDecimal.ONE)));
        when(materialRepository.findByIdAndClinicId(materialId, clinicId)).thenReturn(Optional.of(material(true, false)));
        assertThrows(IllegalArgumentException.class, () -> service.addSupplierMaterial(userId, clinicId, supplierId,
                new AddSupplierMaterialCommand(materialId, BigDecimal.ZERO)));
    }

    @Test
    void createsPurchaseOrderAndPublishesOnlyWhenLinkedToBankAccount() {
        UUID bankAccountId = UUID.randomUUID();
        PurchaseOrder order = service.createPurchaseOrder(userId, clinicId, orderCommand(bankAccountId,
                List.of(new CreatePurchaseOrderLineCommand(materialId, new BigDecimal("3"), new BigDecimal("12.50")))));
        assertEquals(PurchaseOrderStatus.DRAFT, order.getStatus());
        assertTrue(order.getFolio().startsWith("OC-"));
        assertEquals("Guantes", order.getLines().getFirst().getMaterialName());
        assertEquals(new BigDecimal("37.50"), order.total());
        ArgumentCaptor<Object> eventCaptor = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher).publish(eq(DomainEventRoutingKeys.PURCHASE_ORDER_CREATED), eventCaptor.capture());
        PurchaseOrderCreatedEvent event = (PurchaseOrderCreatedEvent) eventCaptor.getValue();
        assertEquals(order.getId(), event.purchaseOrderId());
        assertEquals(bankAccountId, event.bankAccountId());

        service.createPurchaseOrder(userId, clinicId, orderCommand(null,
                List.of(new CreatePurchaseOrderLineCommand(materialId, BigDecimal.ONE, BigDecimal.ONE))));
        verify(eventPublisher).publish(eq(DomainEventRoutingKeys.PURCHASE_ORDER_CREATED), any());
    }

    @Test
    void rejectsInvalidOrdersAndDoesNotPersistThem() {
        assertThrows(IllegalArgumentException.class, () -> service.createPurchaseOrder(userId, clinicId, orderCommand(null, List.of())));
        assertThrows(IllegalArgumentException.class, () -> service.createPurchaseOrder(userId, clinicId,
                orderCommand(null, List.of(new CreatePurchaseOrderLineCommand(materialId, BigDecimal.ZERO, BigDecimal.ONE)))));
        assertThrows(IllegalArgumentException.class, () -> service.createPurchaseOrder(userId, clinicId,
                orderCommand(null, List.of(new CreatePurchaseOrderLineCommand(materialId, BigDecimal.ONE, BigDecimal.ZERO)))));
        assertThrows(IllegalArgumentException.class, () -> service.createPurchaseOrder(userId, clinicId,
                orderCommand(null, List.of(
                        new CreatePurchaseOrderLineCommand(materialId, BigDecimal.ONE, BigDecimal.ONE),
                        new CreatePurchaseOrderLineCommand(materialId, BigDecimal.ONE, BigDecimal.ONE)))));
        assertThrows(IllegalArgumentException.class, () -> service.createPurchaseOrder(userId, clinicId,
                new CreatePurchaseOrderCommand(supplierId, LocalDate.now(), LocalDate.now().minusDays(1), null, null,
                        List.of(new CreatePurchaseOrderLineCommand(materialId, BigDecimal.ONE, BigDecimal.ONE)))));
        verify(orderRepository, never()).save(any());
    }

    @Test
    void transitionsOrderAndEnforcesClinicScopedLookupAndPermissions() {
        PurchaseOrder order = PurchaseOrder.builder().id(UUID.randomUUID()).clinicId(clinicId).status(PurchaseOrderStatus.DRAFT)
                .lines(List.of(PurchaseOrderLine.builder().id(UUID.randomUUID()).orderedQuantity(BigDecimal.ONE).receivedQuantity(BigDecimal.ZERO).unitCost(BigDecimal.ONE).build())).build();
        when(orderRepository.findByIdAndClinicIdForUpdate(order.getId(), clinicId)).thenReturn(Optional.of(order));
        assertEquals(PurchaseOrderStatus.ORDERED, service.markPurchaseOrderOrdered(userId, clinicId, order.getId()).getStatus());
        assertEquals(PurchaseOrderStatus.CANCELLED, service.cancelPurchaseOrder(userId, clinicId, order.getId()).getStatus());
        when(orderRepository.findByIdAndClinicId(order.getId(), clinicId)).thenReturn(Optional.of(order));
        assertEquals(order, service.getPurchaseOrder(userId, clinicId, order.getId()));
        assertTrue(service.listPurchaseOrders(userId, clinicId).isEmpty());
        assertTrue(service.listReceipts(userId, clinicId, order.getId()).isEmpty());

        when(permissionChecker.hasPermission(eq(clinicId), eq(userId), any())).thenReturn(false);
        assertThrows(ClinicAccessDeniedException.class, () -> service.listSuppliers(userId, clinicId));
        assertThrows(ClinicAccessDeniedException.class, () -> service.getPurchaseOrder(userId, clinicId, UUID.randomUUID()));
    }
}
