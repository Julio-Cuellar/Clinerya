package com.jclinical.treatments.infra.adapters.out.persistence;

import com.jclinical.treatments.domain.model.Quotation;
import com.jclinical.treatments.domain.model.TreatmentCatalogItem;
import com.jclinical.treatments.domain.model.Visit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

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
class TreatmentsSqlRepositoriesTest {

    @Mock SpringDataQuotationRepository quotationData;
    @Mock QuotationMapper quotationMapper;
    @Mock SpringDataVisitRepository visitData;
    @Mock VisitMapper visitMapper;
    @Mock SpringDataTreatmentCatalogRepository catalogData;
    @Mock TreatmentCatalogMapper catalogMapper;
    @InjectMocks SqlQuotationRepository quotations;
    @InjectMocks SqlVisitRepository visits;
    @InjectMocks SqlTreatmentCatalogRepository catalog;

    @Test
    void savesQuotationAndSetsOwningReferenceBeforePersistence() {
        var item = QuotationItemEntity.builder().build();
        var entity = QuotationEntity.builder().items(List.of(item)).build();
        Quotation domain = Quotation.builder().id(UUID.randomUUID()).build();
        when(quotationMapper.toEntity(domain)).thenReturn(entity);
        when(quotationData.save(entity)).thenReturn(entity);
        when(quotationMapper.toDomain(entity)).thenReturn(domain);

        assertSame(domain, quotations.save(domain));
        assertSame(entity, item.getQuotation());
        verify(quotationData).save(entity);
    }

    @Test
    void findsListsAndDeletesQuotations() {
        UUID quotationId = UUID.randomUUID();
        UUID patientId = UUID.randomUUID();
        UUID clinicId = UUID.randomUUID();
        var entity = QuotationEntity.builder().id(quotationId).build();
        Quotation domain = Quotation.builder().id(quotationId).build();
        when(quotationData.findByIdAndPatientIdAndClinicId(quotationId, patientId, clinicId)).thenReturn(Optional.of(entity));
        when(quotationData.findByPatientIdAndClinicIdOrderByCreatedAtDesc(patientId, clinicId)).thenReturn(List.of(entity));
        when(quotationMapper.toDomain(entity)).thenReturn(domain);

        assertEquals(Optional.of(domain), quotations.findByIdAndPatientIdAndClinicId(quotationId, patientId, clinicId));
        assertEquals(List.of(domain), quotations.findByPatientIdAndClinicIdOrderByCreatedAtDesc(patientId, clinicId));
        quotations.deleteById(quotationId);
        verify(quotationData).deleteById(quotationId);
    }

    @Test
    void savesAndQueriesVisitsWithPatientAndClinicOwnershipFilter() {
        UUID visitId = UUID.randomUUID();
        UUID patientId = UUID.randomUUID();
        UUID clinicId = UUID.randomUUID();
        UUID quotationId = UUID.randomUUID();
        var visitEntity = VisitEntity.builder().id(visitId).patientId(patientId).clinicId(clinicId).build();
        Visit visit = new Visit(visitId, clinicId, patientId, quotationId, null, null, null, List.of(), null, null);
        when(visitMapper.toEntity(visit)).thenReturn(visitEntity);
        when(visitData.save(visitEntity)).thenReturn(visitEntity);
        when(visitMapper.toDomain(visitEntity)).thenReturn(visit);
        when(visitData.findByQuotationIdAndPatientIdAndClinicIdOrderByVisitDateDesc(quotationId, patientId, clinicId))
                .thenReturn(List.of(visitEntity));
        when(visitData.findById(visitId)).thenReturn(Optional.of(visitEntity));

        assertSame(visit, visits.save(visit));
        assertEquals(List.of(visit), visits.findByQuotationIdAndPatientIdAndClinicId(quotationId, patientId, clinicId));
        assertEquals(Optional.of(visit), visits.findByIdAndPatientIdAndClinicId(visitId, patientId, clinicId));
        assertFalse(visits.findByIdAndPatientIdAndClinicId(visitId, UUID.randomUUID(), clinicId).isPresent());
        assertFalse(visits.findByIdAndPatientIdAndClinicId(visitId, patientId, UUID.randomUUID()).isPresent());
    }

    @Test
    void savesFindsAndFiltersCatalogItemsByActiveFlag() {
        UUID itemId = UUID.randomUUID();
        UUID clinicId = UUID.randomUUID();
        var entity = TreatmentCatalogItemEntity.builder().id(itemId).clinicId(clinicId).active(true).build();
        var domain = TreatmentCatalogItem.builder().id(itemId).clinicId(clinicId).active(true).build();
        when(catalogMapper.toEntity(domain)).thenReturn(entity);
        when(catalogData.save(entity)).thenReturn(entity);
        when(catalogMapper.toDomain(entity)).thenReturn(domain);
        when(catalogData.findByIdAndClinicId(itemId, clinicId)).thenReturn(Optional.of(entity));
        when(catalogData.findByClinicIdAndActiveTrue(clinicId)).thenReturn(List.of(entity));
        when(catalogData.findByClinicId(clinicId)).thenReturn(List.of(entity));

        assertSame(domain, catalog.save(domain));
        assertEquals(Optional.of(domain), catalog.findByIdAndClinicId(itemId, clinicId));
        assertEquals(List.of(domain), catalog.findByClinicId(clinicId, false));
        assertEquals(List.of(domain), catalog.findByClinicId(clinicId, true));
        assertTrue(catalog.findByClinicId(clinicId, true).getFirst().isActive());
    }
}
