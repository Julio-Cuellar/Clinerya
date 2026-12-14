package com.jclinical.payments.infra.config;

import com.jclinical.agenda.domain.ports.in.OnlineBookingUseCase;
import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.core.payments.PaymentRequestContactPort;
import com.jclinical.payments.domain.account.ClinicPeyAccountPort;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort;
import com.jclinical.payments.domain.issuance.CodiIssuanceService;
import com.jclinical.payments.domain.issuance.HoldRenewalPort;
import com.jclinical.payments.domain.issuance.IssuanceSettings;
import com.jclinical.payments.domain.issuance.IssuanceStore;
import com.jclinical.payments.domain.issuance.PatientPseudonymizer;
import com.jclinical.payments.domain.issuance.PayerContactPort;
import com.jclinical.payments.domain.issuance.PreQrSignalsPort;
import com.jclinical.payments.domain.pey.PeyChargeMode;
import com.jclinical.payments.domain.pey.PeyClientProvider;
import com.jclinical.payments.domain.policy.DepositLimits;
import com.jclinical.payments.domain.policy.DepositPolicyPort;
import com.jclinical.payments.domain.tx.Atomic;
import com.jclinical.payments.infra.adapters.in.messaging.RequestResolvedListener;
import com.jclinical.payments.infra.adapters.in.messaging.RetryRequestedListener;
import com.jclinical.payments.infra.adapters.out.crossmodule.AgendaHoldRenewalAdapter;
import com.jclinical.payments.infra.adapters.out.crossmodule.CorePayerContactAdapter;
import com.jclinical.payments.infra.adapters.out.persistence.JdbcIssuanceStore;
import com.jclinical.payments.infra.adapters.out.persistence.JdbcPreQrSignals;
import com.jclinical.payments.infra.issuance.HmacPatientPseudonymizer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;
import java.time.Duration;
import java.util.Locale;

/**
 * B6/B6b: emision del CoDi. Es opt-in: sin {@code app.payments.codi.issuance-enabled=true} no se crea nada y los
 * mensajes de {@code appointment.request.resolved} y {@code payment.retry.requested} se acumulan en sus colas (la
 * emision real llama a Pey: se enciende solo con credenciales y limites verificados).
 *
 * <p>Propiedades ({@code app.payments.*}):
 * <ul>
 *   <li>{@code codi.max-charge-cents}, {@code pey.max-qr-ttl-seconds}: limites externos (B2), obligatorios.</li>
 *   <li>{@code codi.channel}: {@code QR} (por defecto) o {@code PUSH} (exige telefono; no se usa sin pedirlo).</li>
 *   <li>{@code codi.max-reissues} (2), {@code codi.hold-margin} (ISO-8601, {@code PT10M}), {@code codi.concept}
 *       (40 caracteres, sin datos personales).</li>
 *   <li>{@code antifraud.patient-hmac-secret} (obligatorio, sin valor por defecto, jamas se registra) y
 *       {@code antifraud.patient-hmac-kid} ({@code v1}).</li>
 * </ul>
 * Si falta un obligatorio el arranque falla (no emite sin seudonimizar ni sin limites).
 */
@Configuration
@ConditionalOnProperty(prefix = "app.payments.codi", name = "issuance-enabled", havingValue = "true")
@ConditionalOnProperty(prefix = "app.payments.codi.async-issuance", name = "enabled", havingValue = "false", matchIfMissing = true)
public class CodiIssuanceConfig {

    @Bean
    public IssuanceStore issuanceStore(JdbcTemplate jdbc) {
        return new JdbcIssuanceStore(jdbc);
    }

    @Bean
    public PreQrSignalsPort preQrSignalsPort(JdbcTemplate jdbc) {
        return new JdbcPreQrSignals(jdbc);
    }

    @Bean
    public PayerContactPort payerContactPort(PaymentRequestContactPort contacts) {
        return new CorePayerContactAdapter(contacts);
    }

    @Bean
    public HoldRenewalPort holdRenewalPort(OnlineBookingUseCase booking) {
        return new AgendaHoldRenewalAdapter(booking);
    }

    @Bean
    public PatientPseudonymizer patientPseudonymizer(
            @Value("${app.payments.antifraud.patient-hmac-secret}") String secret,
            @Value("${app.payments.antifraud.patient-hmac-kid:v1}") String keyId) {
        return new HmacPatientPseudonymizer(secret, keyId);
    }

    @Bean
    public IssuanceSettings issuanceSettings(
            @Value("${app.payments.codi.channel:QR}") String channel,
            @Value("${app.payments.codi.max-reissues:2}") int maxReissues,
            @Value("${app.payments.codi.hold-margin:PT10M}") String holdMargin,
            @Value("${app.payments.codi.max-charge-cents}") long maxChargeCents,
            @Value("${app.payments.pey.max-qr-ttl-seconds}") long maxQrTtlSeconds,
            @Value("${app.payments.codi.concept:Anticipo de cita}") String concept) {
        return new IssuanceSettings(PeyChargeMode.valueOf(channel.strip().toUpperCase(Locale.ROOT)), maxReissues,
                Duration.parse(holdMargin.strip()), new DepositLimits(maxChargeCents, Duration.ofSeconds(maxQrTtlSeconds)), concept);
    }

    @Bean
    public CodiIssuanceService codiIssuanceService(IssuanceStore store, PayerContactPort contacts,
                                                   PatientPseudonymizer pseudonymizer, ClinicPeyAccountPort accounts,
                                                   DepositPolicyPort policies, FraudAssessmentPort fraud,
                                                   PreQrSignalsPort signals, HoldRenewalPort holds,
                                                   PeyClientProvider peyClients, DomainEventPublisherPort events,
                                                   Atomic atomic, IssuanceSettings settings) {
        return new CodiIssuanceService(store, contacts, pseudonymizer, accounts, policies, fraud, signals, holds,
                peyClients, events, atomic, settings, Clock.systemUTC());
    }

    @Bean
    public RequestResolvedListener requestResolvedListener(CodiIssuanceService service) {
        return new RequestResolvedListener(service);
    }

    @Bean
    public RetryRequestedListener retryRequestedListener(CodiIssuanceService service) {
        return new RetryRequestedListener(service);
    }
}
