package com.jclinical.cash.infra.adapters.out.persistence;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.List;
import java.util.UUID;

@Repository
public interface SpringDataCodiQrIntentRepository extends JpaRepository<CodiQrIntentEntity, UUID> {

    Optional<CodiQrIntentEntity> findByClinicIdAndTicketId(UUID clinicId, UUID ticketId);

    List<CodiQrIntentEntity> findByClinicIdOrderByCreatedAtDesc(UUID clinicId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select intent from CodiQrIntentEntity intent where intent.clinicId = :clinicId and intent.ticketId = :ticketId")
    Optional<CodiQrIntentEntity> findByClinicIdAndTicketIdForUpdate(
            @Param("clinicId") UUID clinicId,
            @Param("ticketId") UUID ticketId);
}
