package com.jclinical.payments.domain.settings;

import com.jclinical.payments.domain.policy.DepositMode;

/** Estado guardado y límites de captura; montos en centavos y vigencia en segundos. */
public record DepositPolicyView(boolean enabled, DepositMode mode, Long fixedAmountCents,
                                Integer percentBasisPoints, long qrTtlSeconds,
                                long maxFixedAmountCents, long minQrTtlSeconds, long maxQrTtlSeconds) {}
