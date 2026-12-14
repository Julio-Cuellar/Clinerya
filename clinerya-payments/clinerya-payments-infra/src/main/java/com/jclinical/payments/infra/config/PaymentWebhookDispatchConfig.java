package com.jclinical.payments.infra.config;

import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.payments.domain.agenda.HoldReadPort;
import com.jclinical.payments.domain.conflict.HardConflictService;
import com.jclinical.payments.domain.fraud.PostWebhookContextPort;
import com.jclinical.payments.domain.intent.IntentSettlementPort;
import com.jclinical.payments.domain.intent.PaymentIntentPort;
import com.jclinical.payments.domain.tx.Atomic;
import com.jclinical.payments.domain.webhook.IntentLinkPort;
import com.jclinical.payments.domain.webhook.WebhookDispatchPort;
import com.jclinical.payments.domain.webhook.WebhookProcessingService;
import com.jclinical.payments.infra.adapters.in.scheduling.PeyWebhookDispatchScheduler;
import com.jclinical.payments.infra.adapters.out.persistence.JdbcIntentLinks;
import com.jclinical.payments.infra.adapters.out.persistence.JdbcIntentSettlement;
import com.jclinical.payments.infra.adapters.out.persistence.JdbcPostWebhookContext;
import com.jclinical.payments.infra.adapters.out.persistence.JdbcWebhookDispatchInbox;
import com.jclinical.payments.infra.events.OutboxPaymentEvents;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;

/**
 * Ensambla B8 (bandeja del webhook de Pey → intent en {@code RISK_PENDING} + {@code fraud.assessment.requested}).
 * Los eventos van al outbox compartido ({@code clinerya-messaging}) en la misma transacción que el cambio de
 * estado. {@link OutboxPaymentEvents} es a la vez el {@link PaymentOutboxPort} de B11/B14 (override D5).
 *
 * <p>Propiedades: {@code app.payments.pey.settled-event-types} (tipos de evento de pago liquidado, ver
 * {@link PaymentCasesConfig}), {@code app.payments.pey.dispatch.max-attempts} (3: intentos por fila antes de
 * {@code FAILED}), {@code app.payments.pey.dispatch.enabled} (true), {@code app.payments.pey.dispatch.batch-size}
 * (50) y {@code app.payments.pey.dispatch.interval-ms} (2000).
 */
@Configuration
public class PaymentWebhookDispatchConfig {

    @Bean
    public OutboxPaymentEvents outboxPaymentEvents(DomainEventPublisherPort publisher) {
        return new OutboxPaymentEvents(publisher, Clock.systemUTC());
    }

    @Bean
    public WebhookDispatchPort webhookDispatchPort(
            JdbcTemplate jdbc,
            @Value("${app.payments.pey.settled-event-types:codi.qr.payment_received,codi.pn.payment_received}") String types) {
        return new JdbcWebhookDispatchInbox(jdbc, PaymentCasesConfig.parseTypes(types));
    }

    @Bean
    public IntentLinkPort intentLinkPort(JdbcTemplate jdbc) {
        return new JdbcIntentLinks(jdbc);
    }

    @Bean
    public IntentSettlementPort intentSettlementPort(JdbcTemplate jdbc) {
        return new JdbcIntentSettlement(jdbc);
    }

    @Bean
    public PostWebhookContextPort postWebhookContextPort(JdbcTemplate jdbc) {
        return new JdbcPostWebhookContext(jdbc);
    }

    @Bean
    public WebhookProcessingService webhookProcessingService(
            WebhookDispatchPort inbox, IntentLinkPort links, PaymentIntentPort intents, HardConflictService conflicts,
            IntentSettlementPort settlement, PostWebhookContextPort context, HoldReadPort holds,
            OutboxPaymentEvents events, Atomic atomic,
            @Value("${app.payments.pey.dispatch.max-attempts:3}") int maxAttempts) {
        return new WebhookProcessingService(inbox, links, intents, conflicts, settlement, context, holds, events,
                atomic, Clock.systemUTC(), maxAttempts);
    }

    @Bean
    @ConditionalOnProperty(prefix = "app.payments.pey.dispatch", name = "enabled", havingValue = "true",
            matchIfMissing = true)
    public PeyWebhookDispatchScheduler peyWebhookDispatchScheduler(
            WebhookProcessingService service,
            @Value("${app.payments.pey.dispatch.batch-size:50}") int batchSize) {
        return new PeyWebhookDispatchScheduler(service, batchSize);
    }
}
