package com.jclinical.inventory.infra.adapters.in.web;

import com.jclinical.inventory.domain.model.PurchaseOrder;
import com.jclinical.inventory.domain.model.PurchaseOrderLine;
import com.jclinical.inventory.domain.model.PurchaseOrderStatus;
import com.jclinical.inventory.domain.model.PurchaseReceipt;
import com.jclinical.inventory.domain.model.PurchaseReceiptLine;
import com.jclinical.inventory.domain.model.Supplier;
import com.jclinical.inventory.domain.model.SupplierMaterial;
import com.jclinical.inventory.domain.ports.in.ManagePurchasingUseCase;
import com.jclinical.inventory.infra.adapters.in.web.dto.PurchaseOrderRequest;
import com.jclinical.inventory.infra.adapters.in.web.dto.PurchaseReceiptRequest;
import com.jclinical.inventory.infra.adapters.in.web.dto.SupplierMaterialRequest;
import com.jclinical.inventory.infra.adapters.in.web.dto.SupplierRequest;
import com.jclinical.users.infra.security.CurrentUserResolver;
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
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PurchasingControllerTest {
    private final UUID userId = UUID.randomUUID();
    private final UUID clinicId = UUID.randomUUID();
    private final UUID supplierId = UUID.randomUUID();
    private final UUID materialId = UUID.randomUUID();
    private final UUID orderId = UUID.randomUUID();

    @Mock CurrentUserResolver currentUserResolver;
    @Mock ManagePurchasingUseCase purchasingUseCase;

    private PurchasingController controller;

    @BeforeEach
    void setUp() {
        when(currentUserResolver.getCurrentUserId()).thenReturn(userId);
        controller = new PurchasingController(purchasingUseCase, currentUserResolver);
    }

    @Test
    void supplierEndpointsCreateUpdateListAndManageCatalogLinks() {
        Supplier supplier = Supplier.builder().id(supplierId).clinicId(clinicId).name("Proveedor")
                .contactName("Contacto").phone("555").email("proveedor@example.test").taxId("RFC")
                .notes("Preferente").active(true).build();
        SupplierMaterial item = SupplierMaterial.builder().id(UUID.randomUUID()).clinicId(clinicId)
                .supplierId(supplierId).materialId(materialId).materialName("Guantes").unitOfMeasure("pieza")
                .supplierUnitCost(bd("12.5")).receiptCount(2).active(true).build();
        when(purchasingUseCase.createSupplier(any(), any(), any())).thenReturn(supplier);
        when(purchasingUseCase.updateSupplier(any(), any(), any(), any())).thenReturn(supplier);
        when(purchasingUseCase.listSuppliers(userId, clinicId)).thenReturn(List.of(supplier));
        when(purchasingUseCase.listSupplierMaterials(userId, clinicId, supplierId)).thenReturn(List.of(item));
        when(purchasingUseCase.addSupplierMaterial(any(), any(), any(), any())).thenReturn(item);

        var created = controller.createSupplier(clinicId, new SupplierRequest("Proveedor", "Contacto", "555",
                "proveedor@example.test", "RFC", "Preferente", null));
        var updated = controller.updateSupplier(clinicId, supplierId, new SupplierRequest("Proveedor", "Contacto",
                "555", "proveedor@example.test", "RFC", "Preferente", false));
        assertEquals(1, controller.listSuppliers(clinicId).getBody().size());
        var links = controller.listSupplierMaterials(clinicId, supplierId);
        var link = controller.addSupplierMaterial(clinicId, supplierId, new SupplierMaterialRequest(materialId, bd("12.5")));
        var removed = controller.removeSupplierMaterial(clinicId, supplierId, materialId);

        assertEquals(201, created.getStatusCode().value());
        assertEquals("Proveedor", created.getBody().name());
        assertEquals(200, updated.getStatusCode().value());
        assertEquals(2, links.getBody().get(0).receiptCount());
        assertEquals(201, link.getStatusCode().value());
        assertEquals(204, removed.getStatusCode().value());
        ArgumentCaptor<ManagePurchasingUseCase.UpdateSupplierCommand> captor =
                ArgumentCaptor.forClass(ManagePurchasingUseCase.UpdateSupplierCommand.class);
        verify(purchasingUseCase).updateSupplier(eq(userId), eq(clinicId), eq(supplierId), captor.capture());
        assertEquals(false, captor.getValue().active());
        verify(purchasingUseCase).removeSupplierMaterial(userId, clinicId, supplierId, materialId);
    }

    @Test
    void purchaseOrderRoutesMapLinesAndWorkflowActions() {
        PurchaseOrderLine line = PurchaseOrderLine.builder().id(UUID.randomUUID()).materialId(materialId)
                .materialName("Guantes").unitOfMeasure("pieza").orderedQuantity(bd("4"))
                .receivedQuantity(bd("1")).unitCost(bd("10")).build();
        PurchaseOrder order = PurchaseOrder.builder().id(orderId).clinicId(clinicId).supplierId(supplierId)
                .supplierName("Proveedor").folio("OC-1").status(PurchaseOrderStatus.ORDERED)
                .orderDate(LocalDate.of(2026, 1, 1)).expectedDate(LocalDate.of(2026, 1, 10))
                .notes("Urgente").lines(List.of(line)).build();
        when(purchasingUseCase.createPurchaseOrder(any(), any(), any())).thenReturn(order);
        when(purchasingUseCase.getPurchaseOrder(userId, clinicId, orderId)).thenReturn(order);
        when(purchasingUseCase.listPurchaseOrders(userId, clinicId)).thenReturn(List.of(order));
        when(purchasingUseCase.markPurchaseOrderOrdered(userId, clinicId, orderId)).thenReturn(order);
        when(purchasingUseCase.cancelPurchaseOrder(userId, clinicId, orderId)).thenReturn(order);

        var createdWithoutLines = controller.createPurchaseOrder(clinicId, new PurchaseOrderRequest(supplierId,
                LocalDate.of(2026, 1, 1), null, null, null, null));
        var createdWithLines = controller.createPurchaseOrder(clinicId, new PurchaseOrderRequest(supplierId,
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 10), "Urgente", UUID.randomUUID(),
                List.of(new PurchaseOrderRequest.Line(materialId, bd("4"), bd("10")))));
        var listed = controller.listPurchaseOrders(clinicId);
        var found = controller.getPurchaseOrder(clinicId, orderId);
        var ordered = controller.markOrdered(clinicId, orderId);
        var cancelled = controller.cancel(clinicId, orderId);

        assertEquals(201, createdWithoutLines.getStatusCode().value());
        assertEquals(1, createdWithLines.getBody().lines().size());
        assertEquals(bd("3"), createdWithLines.getBody().lines().get(0).remainingQuantity());
        assertEquals(bd("40"), createdWithLines.getBody().total());
        assertEquals(1, listed.getBody().size());
        assertEquals(orderId, found.getBody().id());
        assertEquals(PurchaseOrderStatus.ORDERED, ordered.getBody().status());
        assertEquals(PurchaseOrderStatus.ORDERED, cancelled.getBody().status());
        ArgumentCaptor<ManagePurchasingUseCase.CreatePurchaseOrderCommand> captor =
                ArgumentCaptor.forClass(ManagePurchasingUseCase.CreatePurchaseOrderCommand.class);
        verify(purchasingUseCase, org.mockito.Mockito.times(2)).createPurchaseOrder(any(), any(), captor.capture());
        assertEquals(List.of(), captor.getAllValues().get(0).lines());
        assertEquals(1, captor.getAllValues().get(1).lines().size());
    }

    @Test
    void receiptEndpointsReturnTotalsAndTranslateOptionalLines() {
        PurchaseReceiptLine line = PurchaseReceiptLine.builder().id(UUID.randomUUID()).purchaseOrderLineId(UUID.randomUUID())
                .materialId(materialId).materialName("Guantes").quantity(bd("2")).unitCost(bd("10"))
                .lotNumber("L-2").expirationDate(LocalDate.of(2027, 1, 1)).build();
        PurchaseReceipt receipt = PurchaseReceipt.builder().id(UUID.randomUUID()).clinicId(clinicId)
                .purchaseOrderId(orderId).receivedAt(LocalDateTime.of(2026, 1, 2, 9, 0)).notes("Recibido")
                .lines(List.of(line)).build();
        when(purchasingUseCase.receivePurchaseOrder(any(), any(), any(), any())).thenReturn(receipt);
        when(purchasingUseCase.listReceipts(userId, clinicId, orderId)).thenReturn(List.of(receipt));

        var withoutLines = controller.receive(clinicId, orderId, new PurchaseReceiptRequest(null, null, null));
        var received = controller.receive(clinicId, orderId, new PurchaseReceiptRequest(receipt.getReceivedAt(), "Recibido",
                List.of(new PurchaseReceiptRequest.Line(line.getPurchaseOrderLineId(), bd("2"), bd("10"), "L-2",
                        LocalDate.of(2027, 1, 1)))));
        var listed = controller.listReceipts(clinicId, orderId);

        assertEquals(201, withoutLines.getStatusCode().value());
        assertEquals(bd("20"), received.getBody().total());
        assertEquals(1, received.getBody().lines().size());
        assertEquals("L-2", received.getBody().lines().get(0).lotNumber());
        assertEquals(1, listed.getBody().size());
        ArgumentCaptor<ManagePurchasingUseCase.ReceivePurchaseOrderCommand> captor =
                ArgumentCaptor.forClass(ManagePurchasingUseCase.ReceivePurchaseOrderCommand.class);
        verify(purchasingUseCase, org.mockito.Mockito.times(2)).receivePurchaseOrder(any(), any(), any(), captor.capture());
        assertEquals(List.of(), captor.getAllValues().get(0).lines());
        assertEquals(1, captor.getAllValues().get(1).lines().size());
    }

    private BigDecimal bd(String value) {
        return new BigDecimal(value);
    }
}
