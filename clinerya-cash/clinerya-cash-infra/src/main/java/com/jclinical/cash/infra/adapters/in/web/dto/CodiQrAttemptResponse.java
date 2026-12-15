package com.jclinical.cash.infra.adapters.in.web.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

public record CodiQrAttemptResponse(
        UUID ticketId,
        UUID patientId,
        BigDecimal amount,
        String status,
        LocalDateTime createdAt,
        LocalDateTime expiresAt,
        String peyTransactionId,
        LocalDateTime paidAt,
        List<String> peyTransactionIds,
        String reviewReason
) {}
