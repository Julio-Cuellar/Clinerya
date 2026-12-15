package com.jclinical.cash.infra.adapters.in.web.dto;

import java.util.UUID;
import java.math.BigDecimal;

public record CreateCodiQrRequest(UUID staffId, UUID bankAccountId, BigDecimal amount) {}
