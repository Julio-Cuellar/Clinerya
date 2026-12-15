package com.jclinical.cash.domain.ports.out;

import com.jclinical.cash.domain.model.Ticket;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TicketRepositoryPort {

    Ticket save(Ticket ticket);

    Optional<Ticket> findBySourceRef(UUID sourceRef);

    default Optional<Ticket> findByClinicIdAndIdempotencyKey(UUID clinicId, String idempotencyKey) {
        return Optional.empty();
    }

    default Optional<Ticket> findPendingByIdAndClinicIdForUpdate(UUID ticketId, UUID clinicId) {
        return Optional.empty();
    }

    default List<Ticket> findPendingByClinicId(UUID clinicId) {
        return List.of();
    }

    Optional<Ticket> findByIdAndClinicId(UUID ticketId, UUID clinicId);

    Optional<UUID> findCashSessionIdByIdAndClinicId(UUID ticketId, UUID clinicId);

    Optional<Ticket> findByIdAndClinicIdForUpdate(UUID ticketId, UUID clinicId);

    List<Ticket> findByCashSessionId(UUID cashSessionId, UUID clinicId);

    List<Ticket> findByClinicIdAndRange(UUID clinicId, LocalDateTime from, LocalDateTime to);

    List<Ticket> findByQuotationIdAndClinicId(UUID quotationId, UUID clinicId);

    List<Ticket> findByPatientIdAndClinicId(UUID patientId, UUID clinicId);

    BigDecimal sumActiveCashAmountBySession(UUID cashSessionId);

    BigDecimal sumActiveAmountByQuotation(UUID quotationId, UUID clinicId);

    default BigDecimal sumActiveCollectedAmountByQuotation(UUID quotationId, UUID clinicId) {
        return sumActiveAmountByQuotation(quotationId, clinicId);
    }

    Integer nextFolio(UUID clinicId);
}
