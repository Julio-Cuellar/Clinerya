package com.jclinical.inventory.infra.adapters.out.persistence;

import com.jclinical.inventory.domain.model.InventoryBatch;
import com.jclinical.inventory.domain.model.Material;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.repository.Query;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SqlInventoryRepositoriesTest {

    @Mock SpringDataMaterialRepository materials;
    @Mock MaterialMapper materialMapper;
    @InjectMocks SqlMaterialRepository materialRepository;
    @Mock SpringDataInventoryBatchRepository batches;
    @Mock InventoryBatchMapper batchMapper;
    @InjectMocks SqlInventoryBatchRepository batchRepository;

    @Test
    void savesAndQueriesMaterialsIncludingActiveFilter() {
        UUID id = UUID.randomUUID();
        UUID clinicId = UUID.randomUUID();
        Material domain = org.mockito.Mockito.mock(Material.class);
        MaterialEntity entity = new MaterialEntity();
        when(materialMapper.toEntity(domain)).thenReturn(entity);
        when(materials.save(entity)).thenReturn(entity);
        when(materialMapper.toDomain(entity)).thenReturn(domain);
        assertSame(domain, materialRepository.save(domain));

        when(materials.findByIdAndClinicId(id, clinicId)).thenReturn(Optional.of(entity));
        when(materials.findByIdAndClinicIdForUpdate(id, clinicId)).thenReturn(Optional.of(entity));
        when(materials.findByClinicId(clinicId)).thenReturn(List.of(entity));
        when(materials.findByClinicIdAndActiveTrue(clinicId)).thenReturn(List.of(entity));
        assertEquals(Optional.of(domain), materialRepository.findByIdAndClinicId(id, clinicId));
        assertEquals(Optional.of(domain), materialRepository.findByIdAndClinicIdForUpdate(id, clinicId));
        assertEquals(List.of(domain), materialRepository.findByClinicId(clinicId, true));
        assertEquals(List.of(domain), materialRepository.findByClinicId(clinicId, false));
        verify(materials).findByClinicId(clinicId);
        verify(materials).findByClinicIdAndActiveTrue(clinicId);
    }

    @Test
    void checksInternalCodeAndForwardsNullExcludedMaterialId() {
        UUID clinicId = UUID.randomUUID();
        when(materials.existsByClinicIdAndNormalizedInternalCodeExcludingMaterialId(clinicId, "abc-123", null))
                .thenReturn(true);

        assertTrue(materialRepository.existsByClinicIdAndInternalCodeExcludingMaterialId(
                clinicId, "abc-123", null));

        verify(materials).existsByClinicIdAndNormalizedInternalCodeExcludingMaterialId(clinicId, "abc-123", null);
    }

    @Test
    void duplicateCodeQueryUsesInventorySchemaAndTypesNullableUuidParameters() throws Exception {
        String sql = SpringDataMaterialRepository.class
                .getMethod("existsByClinicIdAndNormalizedInternalCodeExcludingMaterialId", UUID.class,
                        String.class, UUID.class)
                .getAnnotation(Query.class).value().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);

        assertTrue(sql.contains("from inventory.materials"));
        assertTrue(sql.contains("cast(:excludedmaterialid as uuid) is null"));
        assertTrue(sql.contains("id <> cast(:excludedmaterialid as uuid)"));
    }

    @Test
    void savesAndQueriesBatchesForLockingAvailabilityAndExpiration() {
        UUID id = UUID.randomUUID();
        UUID clinicId = UUID.randomUUID();
        UUID materialId = UUID.randomUUID();
        BigDecimal quantity = new BigDecimal("2.5000");
        LocalDate asOfDate = LocalDate.of(2026, 6, 1);
        InventoryBatch domain = org.mockito.Mockito.mock(InventoryBatch.class);
        InventoryBatchEntity entity = new InventoryBatchEntity();
        when(batchMapper.toEntity(domain)).thenReturn(entity);
        when(batches.save(entity)).thenReturn(entity);
        when(batchMapper.toDomain(entity)).thenReturn(domain);
        assertSame(domain, batchRepository.save(domain));

        when(batches.findByIdAndClinicId(id, clinicId)).thenReturn(Optional.of(entity));
        when(batches.findByIdAndClinicIdForUpdate(id, clinicId)).thenReturn(Optional.empty());
        when(batches.findByMaterialIdAndClinicIdOrderByExpirationAsc(materialId, clinicId)).thenReturn(List.of(entity));
        when(batches.findAvailableForConsumption(materialId, clinicId, quantity, PageRequest.of(0, 1)))
                .thenReturn(List.of(entity));
        when(batches.findAvailableForConsumptionForUpdate(materialId, clinicId)).thenReturn(List.of(entity));
        when(batches.findExpiredWithRemainingForUpdate(clinicId, asOfDate)).thenReturn(List.of(entity));
        assertEquals(Optional.of(domain), batchRepository.findByIdAndClinicId(id, clinicId));
        assertTrue(batchRepository.findByIdAndClinicIdForUpdate(id, clinicId).isEmpty());
        assertEquals(List.of(domain), batchRepository.findByMaterialIdAndClinicId(materialId, clinicId));
        assertEquals(Optional.of(domain), batchRepository.findFirstAvailableForConsumption(materialId, clinicId, quantity));
        assertEquals(List.of(domain), batchRepository.findAvailableForConsumptionForUpdate(materialId, clinicId));
        assertEquals(List.of(domain), batchRepository.findExpiredWithRemainingForUpdate(clinicId, asOfDate));

        when(batches.findAvailableForConsumption(materialId, clinicId, quantity, PageRequest.of(0, 1))).thenReturn(List.of());
        assertTrue(batchRepository.findFirstAvailableForConsumption(materialId, clinicId, quantity).isEmpty());
        verify(batches).findAvailableForConsumptionForUpdate(materialId, clinicId);
        verify(batches).findExpiredWithRemainingForUpdate(clinicId, asOfDate);
    }
}
