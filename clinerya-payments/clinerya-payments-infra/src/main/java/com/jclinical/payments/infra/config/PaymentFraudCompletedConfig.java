package com.jclinical.payments.infra.config;

import com.jclinical.payments.domain.events.PaymentEventsPort;
import com.jclinical.payments.domain.fraud.FraudCompletedService;
import com.jclinical.payments.domain.fraud.FraudReviewPort;
import com.jclinical.payments.domain.intent.IntentSettlementPort;
import com.jclinical.payments.domain.intent.PaymentIntentPort;
import com.jclinical.payments.domain.ledger.PaymentLedgerPort;
import com.jclinical.payments.domain.review.PaymentOutboxPort;
import com.jclinical.payments.domain.tx.Atomic;
import com.jclinical.payments.infra.adapters.out.persistence.JdbcFraudReviews;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Ensambla B9: {@code fraud.assessment.completed} (POST_WEBHOOK) lleva el intent de {@code RISK_PENDING} a
 * {@code PAID} o {@code REVIEW_REQUIRED} y publica {@code payment.codi.confirmed} por el outbox de Payments
 * ({@link PaymentWebhookDispatchConfig#outboxPaymentEvents}), todo en una transacción.
 */
@Configuration
public class PaymentFraudCompletedConfig {

    @Bean
    public FraudReviewPort fraudReviewPort(JdbcTemplate jdbc) {
        return new JdbcFraudReviews(jdbc);
    }

    @Bean
    public FraudCompletedService fraudCompletedService(
            FraudReviewPort reviews, PaymentIntentPort intents, PaymentLedgerPort ledger,
            IntentSettlementPort settlement, PaymentOutboxPort outbox, PaymentEventsPort events, Atomic atomic) {
        return new FraudCompletedService(reviews, intents, ledger, settlement, outbox, events, atomic);
    }
}
