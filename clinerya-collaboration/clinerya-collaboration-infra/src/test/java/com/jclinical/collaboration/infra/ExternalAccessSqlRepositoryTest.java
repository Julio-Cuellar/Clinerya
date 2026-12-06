package com.jclinical.collaboration.infra;

import com.jclinical.collaboration.domain.model.AccessLevel;
import com.jclinical.collaboration.domain.model.ExternalAccessGrant;
import com.jclinical.collaboration.domain.model.ExternalAccessStatus;
import com.jclinical.collaboration.infra.adapters.out.persistence.ExternalAccessGrantEntity;
import com.jclinical.collaboration.infra.adapters.out.persistence.ExternalAccessGrantMapper;
import com.jclinical.collaboration.infra.adapters.out.persistence.SpringDataExternalAccessGrantRepository;
import com.jclinical.collaboration.infra.adapters.out.persistence.SqlExternalAccessGrantRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ExternalAccessSqlRepositoryTest {

    @Mock SpringDataExternalAccessGrantRepository springData;
    @Mock ExternalAccessGrantMapper mapper;
    @InjectMocks SqlExternalAccessGrantRepository repository;

    @Test
    void delegatesPersistenceAndLookupMapping() {
        UUID grantId = UUID.randomUUID();
        UUID clinicId = UUID.randomUUID();
        UUID patientId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        var entity = ExternalAccessGrantEntity.builder().id(grantId).build();
        var grant = ExternalAccessGrant.builder().id(grantId).build();
        when(mapper.toEntity(grant)).thenReturn(entity);
        when(springData.save(entity)).thenReturn(entity);
        when(mapper.toDomain(entity)).thenReturn(grant);
        when(springData.findById(grantId)).thenReturn(Optional.of(entity));
        when(springData.findBySourceClinicId(clinicId)).thenReturn(List.of(entity));
        when(springData.findByExternalUserId(userId)).thenReturn(List.of(entity));
        when(springData.findByExternalUserIdAndSourceClinicIdAndPatientIdAndStatus(
                userId, clinicId, patientId, ExternalAccessStatus.ACCEPTED.name())).thenReturn(Optional.of(entity));
        when(springData.findByInvitedEmailIgnoreCaseAndExternalUserIdIsNullAndStatus(
                "doctor@example.com", ExternalAccessStatus.PENDING.name())).thenReturn(List.of(entity));
        when(springData.existsBySourceClinicIdAndPatientIdAndExternalUserIdAndStatusIn(
                clinicId, patientId, userId, List.of("PENDING", "ACCEPTED"))).thenReturn(true);
        when(springData.existsBySourceClinicIdAndPatientIdAndInvitedEmailIgnoreCaseAndStatusIn(
                clinicId, patientId, "doctor@example.com", List.of("PENDING", "ACCEPTED"))).thenReturn(false);

        assertEquals(grant, repository.save(grant));
        assertEquals(Optional.of(grant), repository.findById(grantId));
        assertEquals(List.of(grant), repository.findBySourceClinicId(clinicId));
        assertEquals(List.of(grant), repository.findByExternalUserId(userId));
        assertEquals(Optional.of(grant), repository.findActiveByExternalUserIdAndClinicIdAndPatientId(userId, clinicId, patientId));
        assertTrue(repository.existsActiveOrPendingByClinicIdAndPatientIdAndExternalUserId(clinicId, patientId, userId));
        assertTrue(!repository.existsActiveOrPendingByClinicIdAndPatientIdAndEmail(clinicId, patientId, "doctor@example.com"));
        assertEquals(List.of(grant), repository.findPendingByInvitedEmailIgnoreCaseAndExternalUserIdIsNull("doctor@example.com"));
        verify(springData).findByInvitedEmailIgnoreCaseAndExternalUserIdIsNullAndStatus(
                "doctor@example.com", ExternalAccessStatus.PENDING.name());
    }
}
