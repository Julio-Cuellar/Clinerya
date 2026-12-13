package com.jclinical.payments.infra.config;

import com.jclinical.agenda.domain.ports.in.OnlineBookingUseCase;
import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.core.payments.PaymentRequestContactPort;
import com.jclinical.payments.domain.account.ClinicPeyAccountPort;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort;
import com.jclinical.payments.domain.issuance.CodiIssuanceService;
import com.jclinical.payments.domain.issuance.IssuanceSettings;
import com.jclinical.payments.domain.pey.PeyChargeMode;
import com.jclinical.payments.domain.pey.PeyClientProvider;
import com.jclinical.payments.domain.policy.DepositPolicyPort;
import com.jclinical.payments.domain.tx.Atomic;
import com.jclinical.payments.infra.adapters.in.messaging.RequestResolvedListener;
import com.jclinical.payments.infra.adapters.in.messaging.RetryRequestedListener;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.context.PropertyPlaceholderAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * B6: el flujo de emision es opt-in ({@code app.payments.codi.issuance-enabled}) y, activado, exige todas sus
 * dependencias y el secreto del seudonimo del paciente (fail-fast, no fail-open). El canal por defecto es QR.
 */
class CodiIssuanceConfigTest {

    private static final String SECRET = "app.payments.antifraud.patient-hmac-secret=un-secreto-de-prueba-largo-123456";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(PropertyPlaceholderAutoConfiguration.class))
            .withUserConfiguration(CodiIssuanceConfig.class)
            .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
            .withBean(Atomic.class, () -> Atomic.NONE)
            .withBean(PeyClientProvider.class, () -> mock(PeyClientProvider.class))
            .withBean(FraudAssessmentPort.class, () -> mock(FraudAssessmentPort.class))
            .withBean(OnlineBookingUseCase.class, () -> mock(OnlineBookingUseCase.class))
            .withBean(PaymentRequestContactPort.class, () -> mock(PaymentRequestContactPort.class))
            .withBean(ClinicPeyAccountPort.class, () -> mock(ClinicPeyAccountPort.class))
            .withBean(DepositPolicyPort.class, () -> mock(DepositPolicyPort.class))
            .withBean(DomainEventPublisherPort.class, () -> mock(DomainEventPublisherPort.class));

    @Test
    void isOffByDefault() {
        runner.run(context -> {
            assertThat(context).doesNotHaveBean(CodiIssuanceService.class);
            assertThat(context).doesNotHaveBean(RequestResolvedListener.class);
            assertThat(context).doesNotHaveBean(RetryRequestedListener.class);
        });
    }

    @Test
    void isOffWhenExplicitlyDisabled() {
        runner.withPropertyValues("app.payments.codi.issuance-enabled=false", SECRET)
                .run(context -> assertThat(context).doesNotHaveBean(CodiIssuanceService.class));
    }

    @Test
    void whenEnabledItWiresTheServiceAndBothListenersWithQrAsTheDefaultChannel() {
        runner.withPropertyValues("app.payments.codi.issuance-enabled=true", SECRET,
                "app.payments.codi.max-charge-cents=100000000", "app.payments.pey.max-qr-ttl-seconds=3600")
                .run(context -> {
                    assertThat(context).hasSingleBean(CodiIssuanceService.class);
                    assertThat(context).hasSingleBean(RequestResolvedListener.class);
                    assertThat(context).hasSingleBean(RetryRequestedListener.class);
                    IssuanceSettings settings = context.getBean(IssuanceSettings.class);
                    assertEquals(PeyChargeMode.QR, settings.channel());
                    assertEquals(Duration.ofMinutes(10), settings.holdMargin());
                    assertEquals(100_000_000L, settings.limits().maxChargeCents());
                    assertEquals(Duration.ofSeconds(3600), settings.limits().maxQrTtl());
                    assertEquals(2, settings.maxReissues());
                    assertEquals("Anticipo de cita", settings.concept());
                });
    }

    @Test
    void pushIsOnlyUsedWhenExplicitlyConfigured() {
        runner.withPropertyValues("app.payments.codi.issuance-enabled=true", SECRET,
                "app.payments.codi.max-charge-cents=1000", "app.payments.pey.max-qr-ttl-seconds=3600",
                "app.payments.codi.channel=PUSH")
                .run(context -> assertEquals(PeyChargeMode.PUSH, context.getBean(IssuanceSettings.class).channel()));
    }

    @Test
    void enabledWithoutTheHmacSecretFailsToStartInsteadOfIssuingWithoutPseudonymization() {
        runner.withPropertyValues("app.payments.codi.issuance-enabled=true",
                "app.payments.codi.max-charge-cents=1000", "app.payments.pey.max-qr-ttl-seconds=3600")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void anUnknownChannelFailsToStart() {
        runner.withPropertyValues("app.payments.codi.issuance-enabled=true", SECRET,
                "app.payments.codi.max-charge-cents=1000", "app.payments.pey.max-qr-ttl-seconds=3600",
                "app.payments.codi.channel=SMS")
                .run(context -> assertThat(context).hasFailed());
    }
}
