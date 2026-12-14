package com.jclinical.payments.domain.digital;

import com.jclinical.payments.domain.intent.PaymentIntentStatus;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/**
 * Filtros de la lista. Todos opcionales salvo la paginación. El rango es {@code [from, to)} en UTC sobre
 * {@code created_at}. {@code onlyErrors} = ISSUE_FAILED, UNKNOWN, REVIEW_REQUIRED, CANCELLED o job NEEDS_REVIEW.
 * {@code size} entre 1 y 100; {@code page} base 0.
 */
public record DigitalPaymentsFilter(Set<PaymentIntentStatus> statuses, Instant from, Instant to, Long minAmountCents,
                                    Long maxAmountCents, UUID patientId, UUID requestId, boolean onlyErrors, int page, int size) {

    public static final int MAX_SIZE = 100;

    public DigitalPaymentsFilter {
        statuses = statuses == null ? Set.of() : Set.copyOf(statuses);
        if (page < 0) throw new IllegalArgumentException("page");
        if (size < 1 || size > MAX_SIZE) throw new IllegalArgumentException("size");
        if (from != null && to != null && !from.isBefore(to)) throw new IllegalArgumentException("range");
        if (minAmountCents != null && maxAmountCents != null && minAmountCents > maxAmountCents) {
            throw new IllegalArgumentException("amount");
        }
    }
}
