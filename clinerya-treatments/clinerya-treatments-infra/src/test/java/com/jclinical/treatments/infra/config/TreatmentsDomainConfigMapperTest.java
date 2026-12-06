package com.jclinical.treatments.infra.config;

import com.jclinical.treatments.domain.model.ItemProgressStatus;
import com.jclinical.treatments.domain.model.Quotation;
import com.jclinical.treatments.domain.model.QuotationItem;
import com.jclinical.treatments.domain.model.QuotationItemMaterial;
import com.jclinical.treatments.domain.model.QuotationStatus;
import com.jclinical.treatments.domain.model.TreatmentCatalogItem;
import com.jclinical.treatments.domain.model.TreatmentCatalogMaterial;
import com.jclinical.treatments.domain.model.Visit;
import com.jclinical.treatments.domain.model.VisitLineItem;
import com.jclinical.treatments.domain.model.VisitMaterialUsage;
import com.jclinical.treatments.infra.adapters.out.persistence.QuotationEntity;
import com.jclinical.treatments.infra.adapters.out.persistence.QuotationItemEntity;
import com.jclinical.treatments.infra.adapters.out.persistence.TreatmentCatalogItemEntity;
import com.jclinical.treatments.infra.adapters.out.persistence.VisitEntity;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class TreatmentsDomainConfigMapperTest {

    private final TreatmentsDomainConfig config = new TreatmentsDomainConfig();

    @Test
    void mapsCatalogQuotationAndVisitHierarchiesInBothDirections() {
        var catalogMaterialMapper = config.treatmentCatalogMaterialMapper();
        var catalogMapper = config.treatmentCatalogMapper(catalogMaterialMapper);
        UUID clinicId = UUID.randomUUID();
        UUID materialId = UUID.randomUUID();
        var catalog = TreatmentCatalogItem.builder().id(UUID.randomUUID()).clinicId(clinicId).name("Cleaning")
                .category("PREVENTIVE").defaultPrice(new BigDecimal("50")).active(true)
                .materials(List.of(TreatmentCatalogMaterial.builder().id(UUID.randomUUID()).materialId(materialId)
                        .materialName("Paste").typicalQuantity(BigDecimal.ONE).build())).build();

        TreatmentCatalogItemEntity catalogEntity = catalogMapper.toEntity(catalog);
        assertEquals(catalogEntity, catalogEntity.getMaterials().getFirst().getCatalogItem());
        assertEquals(materialId, catalogMapper.toDomain(catalogEntity).getMaterials().getFirst().getMaterialId());

        var quotationMaterialMapper = config.quotationItemMaterialMapper();
        var quotationItemMapper = config.quotationItemMapper(quotationMaterialMapper);
        var quotationMapper = config.quotationMapper(quotationItemMapper);
        UUID patientId = UUID.randomUUID();
        var item = QuotationItem.builder().id(UUID.randomUUID()).description("Filling")
                .laborCharge(new BigDecimal("100")).progressStatus(ItemProgressStatus.IN_PROGRESS)
                .materials(List.of(QuotationItemMaterial.builder().id(UUID.randomUUID()).materialId(materialId)
                        .materialName("Resin").estimatedQuantity(new BigDecimal("2"))
                        .unitCostAtQuote(new BigDecimal("5")).build())).build();
        var quotation = Quotation.builder().id(UUID.randomUUID()).clinicId(clinicId).patientId(patientId)
                .quotationDate(LocalDate.of(2026, 7, 1)).status(QuotationStatus.SENT).items(List.of(item)).build();
        QuotationEntity quotationEntity = quotationMapper.toEntity(quotation);
        QuotationItemEntity itemEntity = quotationEntity.getItems().getFirst();
        assertEquals(quotationEntity, itemEntity.getQuotation());
        assertEquals(itemEntity, itemEntity.getMaterials().getFirst().getQuotationItem());
        Quotation roundTrip = quotationMapper.toDomain(quotationEntity);
        assertEquals(QuotationStatus.SENT, roundTrip.getStatus());
        assertEquals(ItemProgressStatus.IN_PROGRESS, roundTrip.getItems().getFirst().getProgressStatus());
        assertEquals(new BigDecimal("10.00"), roundTrip.getItems().getFirst().materialsTotal());

        var visitMapper = config.visitMapper();
        var visit = new Visit(UUID.randomUUID(), clinicId, patientId, quotation.getId(), LocalDate.of(2026, 7, 2),
                UUID.randomUUID(), "follow-up", List.of(new VisitLineItem(UUID.randomUUID(), item.getId(),
                List.of(new VisitMaterialUsage(UUID.randomUUID(), materialId, "Resin", new BigDecimal("1.5"))))), null, null);
        VisitEntity visitEntity = visitMapper.toEntity(visit);
        var lineEntity = visitEntity.getItems().getFirst();
        assertEquals(visitEntity, lineEntity.getVisit());
        assertEquals(lineEntity, lineEntity.getMaterials().getFirst().getVisitLineItem());
        Visit visitRoundTrip = visitMapper.toDomain(visitEntity);
        assertEquals(materialId, visitRoundTrip.getItems().getFirst().getMaterialsUsed().getFirst().getMaterialId());
        assertEquals(new BigDecimal("1.5"), visitRoundTrip.getItems().getFirst().getMaterialsUsed().getFirst().getActualQuantity());
    }

    @Test
    void handlesNullMapperInputsAndNormalizesNullCollections() {
        var catalogMaterialMapper = config.treatmentCatalogMaterialMapper();
        var catalogMapper = config.treatmentCatalogMapper(catalogMaterialMapper);
        var quotationMaterialMapper = config.quotationItemMaterialMapper();
        var quotationItemMapper = config.quotationItemMapper(quotationMaterialMapper);
        var quotationMapper = config.quotationMapper(quotationItemMapper);
        var visitMapper = config.visitMapper();

        assertNull(catalogMaterialMapper.toEntity(null));
        assertNull(catalogMaterialMapper.toDomain(null));
        assertNull(catalogMapper.toEntity(null));
        assertNull(catalogMapper.toDomain(null));
        assertNull(quotationMaterialMapper.toEntity(null));
        assertNull(quotationMaterialMapper.toDomain(null));
        assertNull(quotationItemMapper.toEntity(null));
        assertNull(quotationItemMapper.toDomain(null));
        assertNull(quotationMapper.toEntity(null));
        assertNull(quotationMapper.toDomain(null));
        assertNull(visitMapper.toEntity(null));
        assertNull(visitMapper.toDomain(null));

        var catalogEntity = catalogMapper.toEntity(TreatmentCatalogItem.builder().materials(null).build());
        assertNotNull(catalogEntity.getMaterials());
        assertEquals(0, catalogEntity.getMaterials().size());
        var quotationEntity = quotationMapper.toEntity(Quotation.builder().items(null).build());
        assertEquals(0, quotationEntity.getItems().size());
        assertNull(quotationEntity.getStatus());
        var itemEntity = quotationItemMapper.toEntity(QuotationItem.builder().materials(null).progressStatus(null).build());
        assertEquals("PENDING", itemEntity.getProgressStatus());
        assertEquals(0, itemEntity.getMaterials().size());
        var visitEntity = visitMapper.toEntity(new Visit(null, null, null, null, null, null, null, null, null, null));
        assertEquals(0, visitEntity.getItems().size());

        var entityWithNullCollections = VisitEntity.builder().items(null).build();
        assertEquals(0, visitMapper.toDomain(entityWithNullCollections).getItems().size());
        var quotationWithNullCollections = QuotationEntity.builder().items(null).status(null).build();
        var mappedQuotation = quotationMapper.toDomain(quotationWithNullCollections);
        assertEquals(0, mappedQuotation.getItems().size());
        assertNull(mappedQuotation.getStatus());
    }
}
