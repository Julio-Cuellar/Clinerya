package com.jclinical.inventory.infra.adapters.out.persistence;

import com.jclinical.inventory.domain.model.Supplier;
import com.jclinical.inventory.domain.model.SupplierMaterial;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SqlSupplierRepositoriesTest {

    @Mock SpringDataSupplierRepository suppliers;
    @InjectMocks SqlSupplierRepository supplierRepository;
    @Mock SpringDataSupplierMaterialRepository supplierMaterials;
    @InjectMocks SqlSupplierMaterialRepository supplierMaterialRepository;

    @Test
    void mapsSupplierForSaveAndClinicQueries() {
        UUID id = UUID.randomUUID();
        UUID clinicId = UUID.randomUUID();
        LocalDateTime created = LocalDateTime.now().minusDays(2);
        LocalDateTime updated = LocalDateTime.now();
        Supplier domain = Supplier.builder().id(id).clinicId(clinicId).name("Dental Supply")
                .contactName("Alex").phone("555-0101").email("alex@example.test").taxId("TAX-1")
                .notes("preferred").active(true).createdAt(created).updatedAt(updated).build();

        when(suppliers.save(org.mockito.ArgumentMatchers.any(SupplierEntity.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        Supplier saved = supplierRepository.save(domain);
        assertEquals(domain.getId(), saved.getId());
        assertEquals(domain.getClinicId(), saved.getClinicId());
        assertEquals(domain.getName(), saved.getName());
        assertEquals(domain.getContactName(), saved.getContactName());
        assertEquals(domain.getPhone(), saved.getPhone());
        assertEquals(domain.getEmail(), saved.getEmail());
        assertEquals(domain.getTaxId(), saved.getTaxId());
        assertEquals(domain.getNotes(), saved.getNotes());
        assertTrue(saved.isActive());
        assertEquals(created, saved.getCreatedAt());
        assertEquals(updated, saved.getUpdatedAt());

        SupplierEntity entity = SupplierEntity.builder().id(id).clinicId(clinicId).name("Dental Supply")
                .contactName("Alex").phone("555-0101").email("alex@example.test").taxId("TAX-1")
                .notes("preferred").active(false).createdAt(created).updatedAt(updated).build();
        when(suppliers.findByIdAndClinicId(id, clinicId)).thenReturn(Optional.of(entity));
        when(suppliers.findByClinicIdOrderByNameAsc(clinicId)).thenReturn(List.of(entity));
        Optional<Supplier> found = supplierRepository.findByIdAndClinicId(id, clinicId);
        assertTrue(found.isPresent());
        assertFalse(found.orElseThrow().isActive());
        assertEquals("TAX-1", found.orElseThrow().getTaxId());
        List<Supplier> byClinic = supplierRepository.findByClinicId(clinicId);
        assertEquals(1, byClinic.size());
        assertEquals("Dental Supply", byClinic.get(0).getName());
        UUID otherClinicId = UUID.randomUUID();
        when(suppliers.findByIdAndClinicId(id, otherClinicId)).thenReturn(Optional.empty());
        assertTrue(supplierRepository.findByIdAndClinicId(id, otherClinicId).isEmpty());
        verify(suppliers).findByClinicIdOrderByNameAsc(clinicId);
    }

    @Test
    void mapsSupplierMaterialForSaveAndActiveQueries() {
        UUID id = UUID.randomUUID();
        UUID clinicId = UUID.randomUUID();
        UUID supplierId = UUID.randomUUID();
        UUID materialId = UUID.randomUUID();
        LocalDateTime supplied = LocalDateTime.now().minusDays(1);
        LocalDateTime created = supplied.minusDays(3);
        LocalDateTime updated = LocalDateTime.now();
        SupplierMaterial domain = SupplierMaterial.builder().id(id).clinicId(clinicId).supplierId(supplierId)
                .materialId(materialId).materialName("Gloves").unitOfMeasure("box")
                .supplierUnitCost(new BigDecimal("12.3400")).lastSuppliedAt(supplied).receiptCount(4)
                .active(true).createdAt(created).updatedAt(updated).build();
        when(supplierMaterials.save(org.mockito.ArgumentMatchers.any(SupplierMaterialEntity.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        SupplierMaterial saved = supplierMaterialRepository.save(domain);
        assertEquals(domain.getId(), saved.getId());
        assertEquals(domain.getClinicId(), saved.getClinicId());
        assertEquals(domain.getSupplierId(), saved.getSupplierId());
        assertEquals(domain.getMaterialId(), saved.getMaterialId());
        assertEquals(domain.getMaterialName(), saved.getMaterialName());
        assertEquals(domain.getUnitOfMeasure(), saved.getUnitOfMeasure());
        assertEquals(domain.getSupplierUnitCost(), saved.getSupplierUnitCost());
        assertEquals(domain.getLastSuppliedAt(), saved.getLastSuppliedAt());
        assertEquals(4, saved.getReceiptCount());
        assertTrue(saved.isActive());
        assertEquals(created, saved.getCreatedAt());
        assertEquals(updated, saved.getUpdatedAt());

        SupplierMaterialEntity inactive = SupplierMaterialEntity.builder().id(id).clinicId(clinicId)
                .supplierId(supplierId).materialId(materialId).materialName("Gloves").unitOfMeasure("box")
                .supplierUnitCost(new BigDecimal("12.3400")).lastSuppliedAt(supplied).receiptCount(4)
                .active(false).createdAt(created).updatedAt(updated).build();
        when(supplierMaterials.findBySupplierIdAndMaterialId(supplierId, materialId)).thenReturn(Optional.of(inactive));
        when(supplierMaterials.findBySupplierIdAndClinicIdAndActiveTrueOrderByMaterialNameAsc(supplierId, clinicId))
                .thenReturn(List.of(inactive));
        assertFalse(supplierMaterialRepository.findBySupplierIdAndMaterialId(supplierId, materialId)
                .orElseThrow().isActive());
        assertEquals(List.of(inactive.getMaterialName()), supplierMaterialRepository
                .findActiveBySupplierIdAndClinicId(supplierId, clinicId).stream()
                .map(SupplierMaterial::getMaterialName).toList());
        UUID otherMaterialId = UUID.randomUUID();
        when(supplierMaterials.findBySupplierIdAndMaterialId(supplierId, otherMaterialId)).thenReturn(Optional.empty());
        assertTrue(supplierMaterialRepository.findBySupplierIdAndMaterialId(supplierId, otherMaterialId).isEmpty());
        verify(supplierMaterials).findBySupplierIdAndClinicIdAndActiveTrueOrderByMaterialNameAsc(supplierId, clinicId);
    }
}
