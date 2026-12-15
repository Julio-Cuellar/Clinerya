package com.jclinical.cash.infra.adapters.in.web.dto;

import java.util.List;
import java.util.UUID;

public record CollectPendingTicketRequest(UUID staffId, List<PaymentLineRequest> paymentLines) {}
