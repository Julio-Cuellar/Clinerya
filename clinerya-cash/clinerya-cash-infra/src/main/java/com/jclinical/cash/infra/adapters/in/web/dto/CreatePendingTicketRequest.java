package com.jclinical.cash.infra.adapters.in.web.dto;

import java.math.BigDecimal;
import java.util.UUID;

public record CreatePendingTicketRequest(
        UUID patientId,
        UUID quotationId,
        String concept,
        UUID createdByStaffId,
        BigDecimal amount
) {}
