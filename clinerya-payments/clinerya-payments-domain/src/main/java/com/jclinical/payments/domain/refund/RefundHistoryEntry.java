package com.jclinical.payments.domain.refund;

import java.time.Instant;
import java.util.UUID;

/** Renglón del historial (append-only) de estados de un reembolso. La nota no lleva datos personales. */
public record RefundHistoryEntry(UUID refundId, RefundStatus status, UUID actorStaffId, String note, Instant at) {
}
