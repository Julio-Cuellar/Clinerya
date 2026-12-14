package com.jclinical.cash.domain.model;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TicketTest {

    @Test
    void calculatesPaymentTotalsAndVoidsAnActiveTicketOnce() {
        UUID staffId = UUID.randomUUID();
        Ticket ticket = Ticket.builder()
                .totalAmount(new BigDecimal("100.00"))
                .discountAmount(new BigDecimal("5.00"))
                .paymentLines(List.of(
                        PaymentLine.builder().method(PaymentMethod.CASH).amount(new BigDecimal("60.00")).build(),
                        PaymentLine.builder().method(PaymentMethod.CARD).amount(new BigDecimal("40.00")).build()))
                .status(TicketStatus.ACTIVE)
                .build();

        assertTrue(ticket.isFullyPaid());
        assertEquals(new BigDecimal("100.00"), ticket.sumPaymentLines());
        assertEquals(new BigDecimal("105.00"), ticket.settledAmount());
        assertEquals(new BigDecimal("60.00"), ticket.cashPortion());

        ticket.voidTicket(staffId, "Duplicado");

        assertEquals(TicketStatus.VOIDED, ticket.getStatus());
        assertEquals(staffId, ticket.getVoidedByStaffId());
        assertEquals("Duplicado", ticket.getVoidReason());
        assertThrows(IllegalStateException.class, () -> ticket.voidTicket(staffId, "Otra vez"));
    }

    @Test
    void settlesTicketWithoutDiscountWhenDiscountIsNull() {
        Ticket ticket = Ticket.builder()
                .totalAmount(new BigDecimal("80.00"))
                .discountAmount(null)
                .build();

        assertEquals(new BigDecimal("80.00"), ticket.settledAmount());
        assertEquals(BigDecimal.ZERO, ticket.sumPaymentLines());
        assertEquals(BigDecimal.ZERO, ticket.cashPortion());
    }
}
