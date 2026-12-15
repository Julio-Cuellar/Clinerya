package com.jclinical.cash.infra.adapters.in.web.dto;

import java.time.LocalDateTime;
import java.math.BigDecimal;
import java.util.List;

public record CodiQrResponse(
        String status,
        String qrImageBase64,
        String qrString,
        LocalDateTime expiresAt,
        BigDecimal amount,
        TicketResponse ticket,
        List<String> peyTransactionIds,
        String reviewReason
) {}
