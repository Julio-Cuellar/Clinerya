package com.jclinical.patients.infra;

import com.jclinical.patients.domain.model.Patient;
import com.jclinical.patients.infra.adapters.out.PatientEntity;
import com.jclinical.patients.infra.adapters.out.PatientMapper;
import com.jclinical.patients.infra.adapters.out.SpringDataPatientRepository;
import com.jclinical.patients.infra.adapters.out.SqlPatientRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SqlPatientRepositoryTest {

    @Mock SpringDataPatientRepository springData;
    @Mock PatientMapper mapper;
    @InjectMocks SqlPatientRepository repository;

    @Test
    void savesAndMapsPatient() {
        Patient patient = Patient.builder().id(UUID.randomUUID()).build();
        PatientEntity entity = PatientEntity.builder().id(patient.getId()).build();
        when(mapper.toEntity(patient)).thenReturn(entity);
        when(springData.save(entity)).thenReturn(entity);
        when(mapper.toDomain(entity)).thenReturn(patient);

        assertSame(patient, repository.save(patient));
        verify(springData).save(entity);
    }

    @Test
    void findsListsChecksExistenceAndDeletesPatients() {
        UUID patientId = UUID.randomUUID();
        UUID clinicId = UUID.randomUUID();
        PatientEntity entity = PatientEntity.builder().id(patientId).build();
        Patient patient = Patient.builder().id(patientId).build();
        when(springData.findById(patientId)).thenReturn(Optional.of(entity));
        when(springData.findByClinicId(clinicId)).thenReturn(List.of(entity));
        when(mapper.toDomain(entity)).thenReturn(patient);
        when(springData.existsByCurpAndClinicId("CURP", clinicId)).thenReturn(true);
        when(springData.existsById(patientId)).thenReturn(true);

        assertEquals(Optional.of(patient), repository.findById(patientId));
        assertEquals(List.of(patient), repository.findByClinicId(clinicId));
        assertEquals(true, repository.existsByCurpAndClinicId("CURP", clinicId));
        assertEquals(true, repository.existsById(patientId));
        repository.deleteById(patientId);
        verify(springData).deleteById(patientId);
    }
}
