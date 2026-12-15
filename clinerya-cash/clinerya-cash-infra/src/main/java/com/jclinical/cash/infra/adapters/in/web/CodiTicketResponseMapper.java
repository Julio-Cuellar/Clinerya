package com.jclinical.cash.infra.adapters.in.web;

import com.jclinical.cash.domain.model.PaymentLine;
import com.jclinical.cash.domain.model.Ticket;
import com.jclinical.cash.infra.adapters.in.web.dto.PaymentLineResponse;
import com.jclinical.cash.infra.adapters.in.web.dto.TicketResponse;

import java.util.List;

public final class CodiTicketResponseMapper {

    private CodiTicketResponseMapper() {}

    public static TicketResponse toResponse(Ticket ticket) {
        List<PaymentLineResponse> paymentLines = ticket.getPaymentLines() == null
                ? List.of()
                : ticket.getPaymentLines().stream().map(CodiTicketResponseMapper::toResponse).toList();
        return new TicketResponse(
                ticket.getId(), ticket.getClinicId(), ticket.getCashSessionId(), ticket.getPatientId(), ticket.getQuotationId(),
                ticket.getFolio(), ticket.getTotalAmount(), ticket.getConcept(), ticket.getCreatedByStaffId(), ticket.getCreatedAt(),
                ticket.getStatus(), ticket.getVoidedByStaffId(), ticket.getVoidedAt(), ticket.getVoidReason(), ticket.getDiscountAmount(),
                ticket.getDiscountAuthorizedByStaffId(), ticket.getDiscountReason(), paymentLines, ticket.paymentStatus());
    }

    private static PaymentLineResponse toResponse(PaymentLine line) {
        return new PaymentLineResponse(line.getId(), line.getMethod(), line.getAmount(), line.getReference(), line.getBankAccountId());
    }
}
