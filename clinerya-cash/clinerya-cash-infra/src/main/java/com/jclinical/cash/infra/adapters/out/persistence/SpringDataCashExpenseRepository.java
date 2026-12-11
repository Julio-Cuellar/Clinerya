package com.jclinical.cash.infra.adapters.out.persistence;

import com.jclinical.cash.domain.model.CashExpenseStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface SpringDataCashExpenseRepository extends JpaRepository<CashExpenseEntity, UUID> {

    Optional<CashExpenseEntity> findByIdAndClinicId(UUID id, UUID clinicId);

    @Query("select e.cashSessionId from CashExpenseEntity e where e.id = :id and e.clinicId = :clinicId")
    Optional<UUID> findCashSessionIdByIdAndClinicId(
            @Param("id") UUID id, @Param("clinicId") UUID clinicId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from CashExpenseEntity e where e.id = :id and e.clinicId = :clinicId")
    Optional<CashExpenseEntity> findByIdAndClinicIdForUpdate(
            @Param("id") UUID id, @Param("clinicId") UUID clinicId);

    List<CashExpenseEntity> findByCashSessionIdAndClinicId(UUID cashSessionId, UUID clinicId);

    @Query("select coalesce(sum(e.amount), 0) from CashExpenseEntity e "
            + "where e.cashSessionId = :cashSessionId and e.status = :status")
    BigDecimal sumActiveAmountBySession(
            @Param("cashSessionId") UUID cashSessionId,
            @Param("status") CashExpenseStatus status);
}
