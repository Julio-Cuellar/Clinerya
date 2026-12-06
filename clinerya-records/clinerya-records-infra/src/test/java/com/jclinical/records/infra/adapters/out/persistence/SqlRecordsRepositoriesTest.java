package com.jclinical.records.infra.adapters.out.persistence;

import com.jclinical.records.domain.model.ClinicalNote;
import com.jclinical.records.domain.model.ClinicalReviewKind;
import com.jclinical.records.domain.model.MedicalHistoryTemplate;
import com.jclinical.records.domain.model.PatientClinicalReview;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SqlRecordsRepositoriesTest {

    @Mock SpringDataPatientClinicalReviewRepository reviews;
    @InjectMocks SqlPatientClinicalReviewRepository reviewRepository;
    @Mock SpringDataClinicalNoteRepository notes;
    @Mock ClinicalNoteMapper noteMapper;
    @InjectMocks SqlClinicalNoteRepository noteRepository;
    @Mock SpringDataMedicalHistoryTemplateRepository templates;
    @Mock MedicalHistoryTemplateMapper templateMapper;
    @InjectMocks SqlMedicalHistoryTemplateRepository templateRepository;

    @Test
    void mapsClinicalReviewsToAndFromPersistence() {
        UUID id = UUID.randomUUID();
        UUID clinicId = UUID.randomUUID();
        UUID patientId = UUID.randomUUID();
        UUID reviewerId = UUID.randomUUID();
        LocalDateTime reviewedAt = LocalDateTime.now();
        PatientClinicalReview domain = PatientClinicalReview.builder().id(id).clinicId(clinicId).patientId(patientId)
                .kind(ClinicalReviewKind.ALLERGIES).noneReported(true).reviewedByUserId(reviewerId)
                .reviewedByUserName("Dr. A").reviewedAt(reviewedAt).build();
        PatientClinicalReviewEntity entity = PatientClinicalReviewEntity.builder().id(id).clinicId(clinicId).patientId(patientId)
                .kind(ClinicalReviewKind.ALLERGIES).noneReported(true).reviewedByUserId(reviewerId)
                .reviewedByUserName("Dr. A").reviewedAt(reviewedAt).build();
        when(reviews.save(any(PatientClinicalReviewEntity.class))).thenReturn(entity);
        PatientClinicalReview saved = reviewRepository.save(domain);
        assertEquals(domain.getId(), saved.getId());
        assertEquals(domain.getClinicId(), saved.getClinicId());
        assertEquals(domain.getPatientId(), saved.getPatientId());
        assertEquals(domain.getKind(), saved.getKind());
        assertEquals(domain.isNoneReported(), saved.isNoneReported());
        assertEquals(domain.getReviewedByUserId(), saved.getReviewedByUserId());
        assertEquals(domain.getReviewedByUserName(), saved.getReviewedByUserName());
        assertEquals(domain.getReviewedAt(), saved.getReviewedAt());
        when(reviews.findByClinicIdAndPatientId(clinicId, patientId)).thenReturn(List.of(entity));
        when(reviews.findByClinicIdAndPatientIdAndKind(clinicId, patientId, ClinicalReviewKind.ALLERGIES)).thenReturn(Optional.of(entity));
        PatientClinicalReview found = reviewRepository.findByClinicIdAndPatientId(clinicId, patientId).getFirst();
        assertEquals(saved.getId(), found.getId());
        assertEquals(saved.getReviewedByUserName(), found.getReviewedByUserName());
        PatientClinicalReview foundByKind = reviewRepository.findByClinicIdAndPatientIdAndKind(clinicId, patientId, ClinicalReviewKind.ALLERGIES).orElseThrow();
        assertEquals(saved.getId(), foundByKind.getId());
    }

    @Test
    void savesAndQueriesClinicalNotesThroughTheirMapper() {
        UUID id = UUID.randomUUID();
        UUID patientId = UUID.randomUUID();
        UUID clinicId = UUID.randomUUID();
        ClinicalNote domain = org.mockito.Mockito.mock(ClinicalNote.class);
        ClinicalNoteEntity entity = new ClinicalNoteEntity();
        when(noteMapper.toEntity(domain)).thenReturn(entity);
        when(notes.save(entity)).thenReturn(entity);
        when(noteMapper.toDomain(entity)).thenReturn(domain);
        assertSame(domain, noteRepository.save(domain));
        when(notes.findByIdAndPatientIdAndClinicId(id, patientId, clinicId)).thenReturn(Optional.of(entity));
        when(notes.findByPatientIdAndClinicIdOrderByCreatedAtDesc(patientId, clinicId)).thenReturn(List.of(entity));
        assertEquals(Optional.of(domain), noteRepository.findByIdAndPatientIdAndClinicId(id, patientId, clinicId));
        assertEquals(List.of(domain), noteRepository.findByPatientIdAndClinicIdOrderByCreatedAtDesc(patientId, clinicId));
    }

    @Test
    void savesAndQueriesHistoryTemplatesAndDelegatesExistenceCheck() {
        UUID id = UUID.randomUUID();
        UUID clinicId = UUID.randomUUID();
        MedicalHistoryTemplate domain = org.mockito.Mockito.mock(MedicalHistoryTemplate.class);
        MedicalHistoryTemplateEntity entity = new MedicalHistoryTemplateEntity();
        when(templateMapper.toEntity(domain)).thenReturn(entity);
        when(templates.save(entity)).thenReturn(entity);
        when(templateMapper.toDomain(entity)).thenReturn(domain);
        assertSame(domain, templateRepository.save(domain));
        when(templates.findByIdAndClinicId(id, clinicId)).thenReturn(Optional.of(entity));
        when(templates.findByClinicId(clinicId)).thenReturn(List.of(entity));
        when(templates.existsByIdAndClinicId(id, clinicId)).thenReturn(true);
        assertEquals(Optional.of(domain), templateRepository.findByIdAndClinicId(id, clinicId));
        assertEquals(List.of(domain), templateRepository.findByClinicId(clinicId));
        assertEquals(true, templateRepository.existsByIdAndClinicId(id, clinicId));
    }
}
