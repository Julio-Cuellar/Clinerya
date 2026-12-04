package com.jclinical.patients.infra;

import com.jclinical.patients.domain.model.Address;
import com.jclinical.patients.domain.model.BloodType;
import com.jclinical.patients.domain.model.EmergencyContact;
import com.jclinical.patients.domain.model.Gender;
import com.jclinical.patients.domain.model.MaritalStatus;
import com.jclinical.patients.domain.model.Patient;
import com.jclinical.patients.infra.adapters.out.PatientEntity;
import com.jclinical.patients.infra.adapters.out.PatientMapper;
import com.jclinical.patients.infra.config.PatientDomainConfig;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PatientDomainConfigTest {

    private final PatientMapper mapper = new PatientDomainConfig().patientMapper();

    @Test
    void mapsPatientAndNestedContactDetailsInBothDirections() {
        UUID id = UUID.randomUUID();
        UUID clinicId = UUID.randomUUID();
        LocalDateTime created = LocalDateTime.of(2026, 1, 2, 3, 4);
        LocalDateTime updated = created.plusDays(1);
        Patient patient = Patient.builder()
                .id(id).clinicId(clinicId).firstName("Ana").lastNamePaterno("López").lastNameMaterno("Pérez")
                .curp("LOPA900101MDFPRN01").dateOfBirth(LocalDate.of(1990, 1, 1)).gender(Gender.FEMALE)
                .phone("5551234567").email("ana@example.com").occupation("Médica")
                .maritalStatus(MaritalStatus.MARRIED).nationality("Mexicana").bloodType(BloodType.O_POSITIVE)
                .address(Address.builder().street("Reforma").outdoorNumber("10").indoorNumber("2")
                        .colonia("Centro").municipality("Cuauhtémoc").state("CDMX").zipCode("06000").build())
                .emergencyContact(EmergencyContact.builder().fullName("Luis López").relationship("Hermano")
                        .phone("5550000000").build())
                .createdAt(created).updatedAt(updated).build();

        PatientEntity entity = mapper.toEntity(patient);

        assertEquals(id, entity.getId());
        assertEquals(clinicId, entity.getClinicId());
        assertEquals("FEMALE", entity.getGender());
        assertEquals("MARRIED", entity.getMaritalStatus());
        assertEquals("O_POSITIVE", entity.getBloodType());
        assertEquals("Reforma", entity.getAddressStreet());
        assertEquals("2", entity.getAddressIndoorNumber());
        assertEquals("06000", entity.getAddressZipCode());
        assertEquals("Luis López", entity.getEmergencyContactFullName());
        assertEquals("Hermano", entity.getEmergencyContactRelationship());
        assertEquals("5550000000", entity.getEmergencyContactPhone());
        assertEquals(created, entity.getCreatedAt());
        assertEquals(updated, entity.getUpdatedAt());

        Patient roundTrip = mapper.toDomain(entity);
        assertEquals(patient.getFirstName(), roundTrip.getFirstName());
        assertEquals(patient.getGender(), roundTrip.getGender());
        assertEquals(patient.getMaritalStatus(), roundTrip.getMaritalStatus());
        assertEquals(patient.getBloodType(), roundTrip.getBloodType());
        assertEquals(patient.getAddress().getMunicipality(), roundTrip.getAddress().getMunicipality());
        assertEquals(patient.getEmergencyContact().getRelationship(), roundTrip.getEmergencyContact().getRelationship());
        assertEquals(patient.getUpdatedAt(), roundTrip.getUpdatedAt());
    }

    @Test
    void handlesNullObjectsAndBlankEnumValues() {
        assertNull(mapper.toEntity(null));
        assertNull(mapper.toDomain(null));

        PatientEntity entity = PatientEntity.builder().gender(" ").maritalStatus(null).bloodType("").build();
        Patient patient = mapper.toDomain(entity);

        assertNull(patient.getGender());
        assertNull(patient.getMaritalStatus());
        assertNull(patient.getBloodType());
        assertNull(mapper.toEntity(Patient.builder().gender(null).maritalStatus(null).bloodType(null).build()).getGender());
    }

    @Test
    void rejectsUnknownPersistedEnumValues() {
        PatientEntity entity = PatientEntity.builder().gender("UNKNOWN").build();

        assertThrows(IllegalArgumentException.class, () -> mapper.toDomain(entity));
    }
}
