package com.jclinical.billing.infra.adapters.out.persistence;

import java.util.UUID;

/** Evento pendiente de la bandeja de salida, con su JSON ya serializado. */
public record BillingOutboxRow(UUID id, String routingKey, String payload, int attempts) {
}
