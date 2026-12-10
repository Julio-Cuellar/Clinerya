package com.jclinical.payments.domain.webhook;

import java.time.Instant;

/** Una notificación de Pey ya verificada, lista para la bandeja de entrada. */
public record InboxEntry(
        String webhookId,
        Instant webhookTimestamp,
        String eventType,
        String transactionId,
        String chargeId,
        Long paidAmountCents,
        String rawBody,
        boolean parsed,
        Instant receivedAt
) {}
