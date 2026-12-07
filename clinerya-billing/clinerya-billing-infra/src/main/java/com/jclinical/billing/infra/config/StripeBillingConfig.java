package com.jclinical.billing.infra.config;

import com.jclinical.billing.domain.ports.out.BillingOutboxPort;
import com.jclinical.billing.domain.ports.out.TransactionRunnerPort;
import com.jclinical.billing.domain.stripe.AppliedInvoicePort;
import com.jclinical.billing.domain.stripe.PlanAssignmentPort;
import com.jclinical.billing.domain.stripe.StripeBillingService;
import com.jclinical.billing.domain.stripe.StripeEventInboxPort;
import com.jclinical.billing.domain.stripe.StripeReconciliationService;
import com.jclinical.billing.domain.stripe.SubscriptionStatePort;
import com.jclinical.billing.domain.stripe.SubscriptionRepositoryPort;
import com.jclinical.billing.infra.adapters.out.persistence.JdbcAppliedInvoiceRepository;
import com.jclinical.billing.infra.adapters.out.persistence.JdbcStripeEventInbox;
import com.jclinical.billing.infra.adapters.out.persistence.JdbcSubscriptionRepository;
import com.jclinical.billing.infra.adapters.out.stripe.CheckoutParamsFactory;
import com.jclinical.billing.infra.adapters.out.stripe.StripeApiGateway;
import com.jclinical.billing.infra.adapters.out.stripe.StripeEventMapper;
import com.jclinical.billing.infra.adapters.out.stripe.StripeGateway;
import com.jclinical.billing.infra.adapters.out.stripe.StripeSignatureVerifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Cableado de Stripe. Solo existe con {@code app.billing.stripe.enabled=true}; las claves vienen
 * de variables de entorno y nunca se escriben en logs ni respuestas.
 */
@Configuration
@ConditionalOnProperty(name = "app.billing.stripe.enabled", havingValue = "true")
public class StripeBillingConfig {

    @Bean
    public StripeSignatureVerifier stripeSignatureVerifier(@Value("${app.billing.stripe.webhook-secret:}") String secret) {
        return new StripeSignatureVerifier(secret);
    }

    @Bean
    public StripeGateway stripeGateway(
            @Value("${app.billing.stripe.secret-key:}") String secretKey,
            @Value("${app.frontend-base-url}") String frontendBaseUrl) {
        if (secretKey == null || secretKey.isBlank()) {
            throw new IllegalStateException("STRIPE_SECRET_KEY no esta configurado.");
        }
        return new StripeApiGateway(secretKey, new CheckoutParamsFactory(frontendBaseUrl));
    }

    @Bean
    public StripeEventInboxPort stripeEventInbox(JdbcTemplate jdbc) {
        return new JdbcStripeEventInbox(jdbc);
    }

    @Bean
    public AppliedInvoicePort appliedInvoices(JdbcTemplate jdbc) {
        return new JdbcAppliedInvoiceRepository(jdbc);
    }

    @Bean
    public SubscriptionRepositoryPort stripeSubscriptions(JdbcTemplate jdbc) {
        return new JdbcSubscriptionRepository(jdbc);
    }

    @Bean
    public StripeBillingService stripeBillingService(
            PlanAssignmentPort plans, SubscriptionRepositoryPort subscriptions, AppliedInvoicePort invoices,
            BillingOutboxPort outbox, TransactionRunnerPort transactions) {
        return new StripeBillingService(plans, subscriptions, invoices, outbox, transactions);
    }

    @Bean
    public StripeReconciliationService stripeReconciliationService(
            StripeBillingService billing, PlanAssignmentPort plans, SubscriptionRepositoryPort subscriptions,
            SubscriptionStatePort remoteState, TransactionRunnerPort transactions) {
        return new StripeReconciliationService(billing, plans, subscriptions, remoteState, transactions);
    }

    @Bean
    public StripeWebhookProcessor stripeWebhookProcessor(StripeEventInboxPort inbox, StripeBillingService service) {
        return new StripeWebhookProcessor(inbox, new StripeEventMapper(), service);
    }
}
