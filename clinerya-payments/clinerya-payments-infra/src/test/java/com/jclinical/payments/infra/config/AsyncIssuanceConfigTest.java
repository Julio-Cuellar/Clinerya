package com.jclinical.payments.infra.config;

import com.jclinical.payments.domain.issuance.IssuanceSettings;
import com.jclinical.payments.domain.issuance.*;
import com.jclinical.payments.domain.issuance.async.*;
import com.jclinical.payments.domain.account.ClinicPeyAccountPort;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort;
import com.jclinical.payments.domain.pey.PeyClientProvider;
import com.jclinical.payments.domain.policy.DepositPolicyPort;
import com.jclinical.payments.domain.tx.Atomic;
import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.core.payments.PaymentRequestContactPort;
import com.jclinical.agenda.domain.ports.in.OnlineBookingUseCase;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.lang.reflect.Proxy;
import java.util.function.Supplier;
import com.jclinical.payments.domain.issuance.PayerContactPort;

import static org.junit.jupiter.api.Assertions.*;

class AsyncIssuanceConfigTest {
    private final AsyncIssuanceConfig config = new AsyncIssuanceConfig();

    @Test
    void bindsPilotDefaultsAndConfiguredQueueLimits() {
        AsyncIssuanceSettings settings = config.asyncIssuanceSettings(4, 1, 100, 10,
                "PT120S", "PT2M", "PT2M", "PT50S");

        assertEquals(4, settings.maxInFlightGlobal());
        assertEquals(1, settings.maxInFlightPerClinic());
        assertEquals(100, settings.queueCapGlobal());
        assertEquals(Duration.ofSeconds(120), settings.lease());
        assertEquals(Duration.ofSeconds(50), settings.shutdownWait());
    }

    @Test
    void asyncConfigurationRejectsPushBecauseQueuedEventMeansQr() {
        IllegalArgumentException failure = assertThrows(IllegalArgumentException.class, () -> config.issuanceSettings("PUSH", 2,
                "PT10M", 100_000, 3600, "Anticipo de cita"));
        assertEquals("H3: el canal PUSH queda fuera del piloto de emisión asíncrona", failure.getMessage());
    }

    @Test
    void asyncConfigurationAcceptsQrChannel() {
        IssuanceSettings settings = config.issuanceSettings("QR", 2, "PT10M", 100_000,
                3600, "Anticipo de cita");
        assertEquals("QR", settings.channel().name());
    }

    @Test
    void createsAsyncAdaptersServicesExecutorAndSchedulerWithNoopMetricsFallback() {
        JdbcTemplate jdbc = new JdbcTemplate();
        config.asyncPreQrSignalsPort(jdbc);
        config.asyncPayerContactPort(mock(PaymentRequestContactPort.class));
        config.asyncHoldRenewalPort(mock(OnlineBookingUseCase.class));
        PatientPseudonymizer pseudonymizer = config.asyncPatientPseudonymizer("test-hmac-secret", "kid-test");
        IssuanceSettings issuanceSettings = config.issuanceSettings("QR", 2, "PT10M", 100_000, 3600, "test");
        AsyncIssuanceSettings async = config.asyncIssuanceSettings(4, 1, 100, 10,
                "PT120S", "PT2M", "PT2M", "PT50S");
        var store = mock(IssuanceStore.class);
        var jobs = mock(IssuanceJobStore.class);
        var events = mock(DomainEventPublisherPort.class);
        var metricsProvider = provider();
        config.issuanceAcceptancePort(store, mock(PayerContactPort.class), pseudonymizer, events, jobs,
                mock(Atomic.class), issuanceSettings, async, metricsProvider);
        var worker = config.issuanceWorker(store, jobs, mock(IssuanceReceiptStore.class),
                mock(ClinicPeyAccountPort.class), mock(DepositPolicyPort.class), mock(FraudAssessmentPort.class),
                mock(PreQrSignalsPort.class), mock(HoldRenewalPort.class), mock(PeyClientProvider.class), events,
                mock(Atomic.class), issuanceSettings, async, metricsProvider);
        var executor = config.issuanceWorkerExecutor(async);
        try {
            var scheduler = config.issuanceWorkerScheduler(jobs, worker, async, executor, metricsProvider);
            scheduler.close();
            assertTrue(executor.isShutdown());
        } finally { executor.shutdownNow(); }
    }

    @SuppressWarnings("unchecked")
    private static <T> T mock(Class<T> type) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> {
            if (method.getReturnType() == boolean.class) return false;
            if (method.getReturnType() == int.class) return 0;
            if (method.getReturnType() == long.class) return 0L;
            return null;
        });
    }

    private static ObjectProvider<IssuanceMetricsPort> provider() {
        return (ObjectProvider<IssuanceMetricsPort>) Proxy.newProxyInstance(ObjectProvider.class.getClassLoader(),
                new Class<?>[]{ObjectProvider.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getIfAvailable") && args != null && args.length == 1
                            && args[0] instanceof Supplier<?> supplier) return supplier.get();
                    return null;
                });
    }
}
