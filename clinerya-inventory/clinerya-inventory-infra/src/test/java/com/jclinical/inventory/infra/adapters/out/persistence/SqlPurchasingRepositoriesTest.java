package com.jclinical.inventory.infra.adapters.out.persistence;

import com.jclinical.inventory.domain.model.PurchaseOrder;
import com.jclinical.inventory.domain.model.PurchaseOrderLine;
import com.jclinical.inventory.domain.model.PurchaseOrderStatus;
import com.jclinical.inventory.domain.model.PurchaseReceipt;
import com.jclinical.inventory.domain.model.PurchaseReceiptLine;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SqlPurchasingRepositoriesTest {

    @Mock SpringDataPurchaseOrderRepository orders;
    @Mock SpringDataPurchaseOrderLineRepository orderLines;
    @InjectMocks SqlPurchaseOrderRepository orderRepository;
    @Mock SpringDataPurchaseReceiptRepository receipts;
    @Mock SpringDataPurchaseReceiptLineRepository receiptLines;
    @InjectMocks SqlPurchaseReceiptRepository receiptRepository;

    @Test
    void savesPurchaseOrderAndLoadsItsLineAggregateAcrossQueries() {
        UUID id = UUID.randomUUID();
        UUID clinicId = UUID.randomUUID();
        UUID supplierId = UUID.randomUUID();
        UUID bankAccountId = UUID.randomUUID();
        UUID materialId = UUID.randomUUID();
        LocalDate orderDate = LocalDate.of(2026, 5, 1);
        LocalDate expectedDate = orderDate.plusDays(7);
        LocalDateTime created = orderDate.atStartOfDay();
        PurchaseOrderLine line = PurchaseOrderLine.builder().id(UUID.randomUUID()).purchaseOrderId(id)
                .materialId(materialId).materialName("Gloves").unitOfMeasure("box")
                .orderedQuantity(new BigDecimal("5")).receivedQuantity(BigDecimal.ONE)
                .unitCost(new BigDecimal("12.50")).lineOrder(1).build();
        PurchaseOrder order = PurchaseOrder.builder().id(id).clinicId(clinicId).supplierId(supplierId)
                .supplierName("Supply Co").bankAccountId(bankAccountId).folio("PO-001")
                .status(PurchaseOrderStatus.ORDERED).orderDate(orderDate).expectedDate(expectedDate)
                .notes("urgent").lines(List.of(line)).createdAt(created).updatedAt(created).build();
        when(orders.save(any(PurchaseOrderEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(orderLines.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));
        PurchaseOrder saved = orderRepository.save(order);
        assertEquals(id, saved.getId());
        assertEquals(clinicId, saved.getClinicId());
        assertEquals(supplierId, saved.getSupplierId());
        assertEquals("Supply Co", saved.getSupplierName());
        assertEquals(bankAccountId, saved.getBankAccountId());
        assertEquals("PO-001", saved.getFolio());
        assertEquals(PurchaseOrderStatus.ORDERED, saved.getStatus());
        assertEquals(orderDate, saved.getOrderDate());
        assertEquals(expectedDate, saved.getExpectedDate());
        assertEquals("urgent", saved.getNotes());
        assertEquals(1, saved.getLines().size());
        assertEquals(line.getOrderedQuantity(), saved.getLines().get(0).getOrderedQuantity());
        assertEquals(line.getUnitCost(), saved.getLines().get(0).getUnitCost());
        verify(orderLines).saveAll(any());

        PurchaseOrderEntity entity = PurchaseOrderEntity.builder().id(id).clinicId(clinicId).supplierId(supplierId)
                .supplierName("Supply Co").bankAccountId(bankAccountId).folio("PO-001")
                .status(PurchaseOrderStatus.ORDERED).orderDate(orderDate).expectedDate(expectedDate)
                .notes("urgent").createdAt(created).updatedAt(created).build();
        PurchaseOrderLineEntity lineEntity = PurchaseOrderLineEntity.builder().id(line.getId())
                .purchaseOrderId(id).materialId(materialId).materialName("Gloves").unitOfMeasure("box")
                .orderedQuantity(new BigDecimal("5")).receivedQuantity(BigDecimal.ONE)
                .unitCost(new BigDecimal("12.50")).lineOrder(1).build();
        when(orders.findByIdAndClinicId(id, clinicId)).thenReturn(Optional.of(entity));
        when(orders.findForUpdate(id, clinicId)).thenReturn(Optional.of(entity));
        when(orders.findByClinicIdOrderByCreatedAtDesc(clinicId)).thenReturn(List.of(entity));
        when(orderLines.findByPurchaseOrderIdOrderByLineOrderAsc(id)).thenReturn(List.of(lineEntity));
        assertEquals("Gloves", orderRepository.findByIdAndClinicId(id, clinicId).orElseThrow().getLines().get(0).getMaterialName());
        assertEquals(1, orderRepository.findByIdAndClinicIdForUpdate(id, clinicId).orElseThrow().getLines().size());
        assertEquals(1, orderRepository.findByClinicId(clinicId).get(0).getLines().size());
        UUID missingId = UUID.randomUUID();
        when(orders.findByIdAndClinicId(missingId, clinicId)).thenReturn(Optional.empty());
        assertTrue(orderRepository.findByIdAndClinicId(missingId, clinicId).isEmpty());
    }

    @Test
    void savesReceiptAndLoadsReceiptLines() {
        UUID id = UUID.randomUUID();
        UUID clinicId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        UUID materialId = UUID.randomUUID();
        LocalDateTime receivedAt = LocalDateTime.now();
        PurchaseReceiptLine line = PurchaseReceiptLine.builder().id(UUID.randomUUID()).receiptId(id)
                .purchaseOrderLineId(UUID.randomUUID()).materialId(materialId).materialName("Gloves")
                .quantity(new BigDecimal("3")).unitCost(new BigDecimal("12.50")).lotNumber("LOT-1")
                .expirationDate(LocalDate.of(2028, 5, 1)).inventoryMovementId(UUID.randomUUID()).build();
        PurchaseReceipt receipt = PurchaseReceipt.builder().id(id).clinicId(clinicId).purchaseOrderId(orderId)
                .receivedAt(receivedAt).notes("received ok").lines(List.of(line)).createdAt(receivedAt).build();
        when(receipts.save(any(PurchaseReceiptEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(receiptLines.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));
        PurchaseReceipt saved = receiptRepository.save(receipt);
        assertEquals(id, saved.getId());
        assertEquals(clinicId, saved.getClinicId());
        assertEquals(orderId, saved.getPurchaseOrderId());
        assertEquals(receivedAt, saved.getReceivedAt());
        assertEquals("received ok", saved.getNotes());
        assertEquals(line.getInventoryMovementId(), saved.getLines().get(0).getInventoryMovementId());
        assertEquals(line.getExpirationDate(), saved.getLines().get(0).getExpirationDate());

        PurchaseReceiptEntity entity = PurchaseReceiptEntity.builder().id(id).clinicId(clinicId)
                .purchaseOrderId(orderId).receivedAt(receivedAt).notes("received ok").createdAt(receivedAt).build();
        PurchaseReceiptLineEntity lineEntity = PurchaseReceiptLineEntity.builder().id(line.getId()).receiptId(id)
                .purchaseOrderLineId(line.getPurchaseOrderLineId()).materialId(materialId).materialName("Gloves")
                .quantity(new BigDecimal("3")).unitCost(new BigDecimal("12.50")).lotNumber("LOT-1")
                .expirationDate(line.getExpirationDate()).inventoryMovementId(line.getInventoryMovementId()).build();
        when(receipts.findByPurchaseOrderIdOrderByReceivedAtDesc(orderId)).thenReturn(List.of(entity));
        when(receiptLines.findByReceiptId(id)).thenReturn(List.of(lineEntity));
        List<PurchaseReceipt> found = receiptRepository.findByPurchaseOrderId(orderId);
        assertEquals(1, found.size());
        assertEquals(1, found.get(0).getLines().size());
        assertEquals("LOT-1", found.get(0).getLines().get(0).getLotNumber());
        assertEquals(line.getInventoryMovementId(), found.get(0).getLines().get(0).getInventoryMovementId());
        verify(receiptLines).saveAll(any());
    }
}
