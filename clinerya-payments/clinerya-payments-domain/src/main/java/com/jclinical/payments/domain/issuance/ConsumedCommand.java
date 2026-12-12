package com.jclinical.payments.domain.issuance;

import java.util.UUID;

/** Fila de {@code payments.consumed_commands}: comando consumido y su resultado. */
public record ConsumedCommand(UUID commandId, String outcome, UUID requestId, String reason) {
}
