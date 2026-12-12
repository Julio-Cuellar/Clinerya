package com.jclinical.payments.infra.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.payments.domain.agenda.HoldReadPort;
import com.jclinical.payments.domain.agenda.HoldStatus;
import com.jclinical.payments.domain.agenda.HoldView;
import com.jclinical.payments.domain.conflict.HardConflictService;
import com.jclinical.payments.domain.intent.PaymentIntentPort;
import com.jclinical.payments.domain.ledger.InboxTransactionSource;
import com.jclinical.payments.domain.ledger.LedgerReprocessService;
import com.jclinical.payments.domain.ledger.PaymentLedgerPort;
import com.jclinical.payments.domain.refund.PaymentRefundPort;
import com.jclinical.payments.domain.refund.RefundService;
import com.jclinical.payments.domain.review.CaseNotificationPort;
import com.jclinical.payments.domain.review.PaymentOutboxPort;
import com.jclinical.payments.domain.review.ReviewCasePort;
import com.jclinical.payments.domain.review.ReviewCaseService;
import com.jclinical.payments.domain.tx.Atomic;
import com.jclinical.payments.infra.adapters.out.persistence.JdbcInboxTransactionSource;
import com.jclinical.payments.infra.adapters.out.persistence.JdbcPaymentIntents;
import com.jclinical.payments.infra.adapters.out.persistence.JdbcPaymentLedger;
import com.jclinical.payments.infra.adapters.out.persistence.JdbcPaymentRefunds;
import com.jclinical.payments.infra.adapters.out.persistence.JdbcReviewCases;
import com.jclinical.core.notifications.NotificationPublisherPort;
import com.jclinical.payments.infra.adapters.out.notification.InAppCaseNotificationAdapter;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;
import java.util.Arrays;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Ensambla el ledger, los casos de revisión, los conflictos duros y los reembolsos (M-casos, B14).
 *
 * <p>{@link HoldReadPort} (D-4) no tiene aún adaptador hacia Agenda: mientras nadie aporte uno se usa
 * un puerto que responde {@link HoldStatus#UNKNOWN}, con lo que un pago tardío se clasifica como
 * {@code LATE} y nunca se adivina {@code SLOT_LOST}. Quien aporte el adaptador real (integración)
 * lo declara como bean y reemplaza este.
 *
 * <p>Propiedad {@code app.payments.pey.settled-event-types} (lista separada por comas, por defecto
 * {@code codi.qr.payment_received,codi.pn.payment_received}, los dos eventos documentados por Pey):
 * tipos de evento de la bandeja que significan pago liquidado.
 */
@Configuration
public class PaymentCasesConfig {

    @Bean
    public PaymentLedgerPort paymentLedgerPort(JdbcTemplate jdbc) {
        return new JdbcPaymentLedger(jdbc);
    }

    @Bean
    public ReviewCasePort reviewCasePort(JdbcTemplate jdbc) {
        return new JdbcReviewCases(jdbc);
    }

    @Bean
    public PaymentIntentPort paymentIntentPort(JdbcTemplate jdbc) {
        return new JdbcPaymentIntents(jdbc);
    }

    @Bean
    public PaymentRefundPort paymentRefundPort(JdbcTemplate jdbc) {
        return new JdbcPaymentRefunds(jdbc);
    }

    @Bean
    public Atomic paymentsAtomic(PlatformTransactionManager transactionManager) {
        return new TransactionTemplateAtomic(transactionManager);
    }

    @Bean
    @ConditionalOnMissingBean(HoldReadPort.class)
    public HoldReadPort unknownHoldReadPort() {
        return holdId -> new HoldView(holdId, HoldStatus.UNKNOWN, null);
    }

    /**
     * Aviso in-app a la clínica al abrirse un caso (H2). Si el ensamblado no incluye el módulo de
     * notificaciones (pruebas, perfiles mínimos) los casos se abren sin aviso.
     */
    @Bean
    @ConditionalOnMissingBean(CaseNotificationPort.class)
    public CaseNotificationPort caseNotificationPort(ObjectProvider<NotificationPublisherPort> publisher) {
        NotificationPublisherPort available = publisher.getIfAvailable();
        return available == null ? CaseNotificationPort.NONE : new InAppCaseNotificationAdapter(available);
    }

    @Bean
    public HardConflictService hardConflictService(PaymentLedgerPort ledger, PaymentIntentPort intents,
                                                   ReviewCasePort cases, HoldReadPort holds, Atomic atomic,
                                                   CaseNotificationPort notifications) {
        return new HardConflictService(ledger, intents, cases, holds, atomic, notifications, Clock.systemUTC(),
                UUID::randomUUID);
    }

    @Bean
    public ReviewCaseService reviewCaseService(ReviewCasePort cases, PaymentIntentPort intents,
                                               PaymentLedgerPort ledger, PaymentOutboxPort outbox,
                                               CaseNotificationPort notifications, Atomic atomic) {
        return new ReviewCaseService(cases, intents, ledger, outbox, notifications, atomic, Clock.systemUTC(),
                UUID::randomUUID);
    }

    @Bean
    public RefundService refundService(PaymentRefundPort refunds, PaymentLedgerPort ledger, Atomic atomic) {
        return new RefundService(refunds, ledger, atomic, Clock.systemUTC(), UUID::randomUUID);
    }

    @Bean
    public InboxTransactionSource inboxTransactionSource(
            JdbcTemplate jdbc, ObjectMapper objectMapper,
            @Value("${app.payments.pey.settled-event-types:codi.qr.payment_received,codi.pn.payment_received}") String settledEventTypes) {
        return new JdbcInboxTransactionSource(jdbc, objectMapper, parseTypes(settledEventTypes));
    }

    @Bean
    public LedgerReprocessService ledgerReprocessService(InboxTransactionSource source, HardConflictService conflicts) {
        return new LedgerReprocessService(source, conflicts);
    }

    @Bean
    @ConditionalOnProperty(prefix = "app.payments.ledger", name = "reprocess-on-startup", havingValue = "true")
    public LedgerReprocessRunner ledgerReprocessRunner(
            LedgerReprocessService service,
            @Value("${app.payments.ledger.reprocess-max-rows:10000}") int maxRows) {
        return new LedgerReprocessRunner(service, maxRows);
    }

    static Set<String> parseTypes(String csv) {
        return Arrays.stream(csv.split(",")).map(String::trim).filter(s -> !s.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }
}
