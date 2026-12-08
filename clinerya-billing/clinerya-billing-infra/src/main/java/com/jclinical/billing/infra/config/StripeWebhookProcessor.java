package com.jclinical.billing.infra.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.jclinical.billing.domain.stripe.BillingEvent;
import com.jclinical.billing.domain.stripe.HandleOutcome;
import com.jclinical.billing.domain.stripe.StripeBillingService;
import com.jclinical.billing.domain.stripe.StripeEventInboxPort;
import com.jclinical.billing.infra.adapters.out.stripe.StripeEventMapper;
import java.time.Instant;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Transactional;

/**
 * Registra el evento en la bandeja y lo aplica en una sola transacción: si el dominio falla
 * se revierte también el registro, de modo que Stripe reintente y el evento no se pierda.
 */
public class StripeWebhookProcessor {

    private static final Logger log = LoggerFactory.getLogger(StripeWebhookProcessor.class);

    private final StripeEventInboxPort inbox;
    private final StripeEventMapper mapper;
    private final StripeBillingService service;

    public StripeWebhookProcessor(StripeEventInboxPort inbox, StripeEventMapper mapper, StripeBillingService service) {
        this.inbox = inbox;
        this.mapper = mapper;
        this.service = service;
    }

    @Transactional
    /**
     * Registra el evento en la bandeja de entrada y, si es nuevo y de un tipo soportado, lo aplica, todo en
     * una transacción. Un evento repetido no vuelve a procesarse.
     *
     * @throws IllegalArgumentException si el cuerpo no es un evento válido
     */
    public WebhookResult process(String payload) {
        JsonNode root = mapper.parse(payload);
        String eventId = root.get("id").asText();
        String type = root.get("type").asText();
        Instant created = Instant.ofEpochSecond(root.get("created").asLong());

        if (!inbox.registerIfNew(eventId, type, created, payload)) {
            log.info("Evento de Stripe repetido, se ignora: id={} type={}", eventId, type);
            return WebhookResult.DUPLICATE_EVENT;
        }
        Optional<BillingEvent> event = mapper.map(root);
        if (event.isEmpty()) {
            return WebhookResult.UNSUPPORTED_EVENT;
        }
        HandleOutcome outcome = service.handle(event.get());
        log.info("Evento de Stripe procesado: id={} type={} resultado={}", eventId, type, outcome);
        return WebhookResult.PROCESSED;
    }
}
