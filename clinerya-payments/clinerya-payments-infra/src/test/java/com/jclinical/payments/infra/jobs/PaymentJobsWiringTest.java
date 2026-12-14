package com.jclinical.payments.infra.jobs;

import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.payments.domain.pey.PeyClientProvider;
import com.jclinical.payments.domain.review.ReviewCaseService;
import com.jclinical.payments.domain.tx.Atomic;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/** B12: los jobs estan APAGADOS por defecto y, encendidos, se ensamblan con metricas y validan el arranque. */
class PaymentJobsWiringTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(PaymentJobsConfig.class)
            .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
            .withBean(DomainEventPublisherPort.class, () -> mock(DomainEventPublisherPort.class))
            .withBean(PeyClientProvider.class, () -> mock(PeyClientProvider.class))
            .withBean(ReviewCaseService.class, () -> mock(ReviewCaseService.class))
            .withBean(Atomic.class, () -> Atomic.NONE);

    @Test
    void withoutTheFlagNothingIsCreatedNotEvenTheScheduler() {
        runner.run(context -> {
            assertTrue(context.getBeansOfType(PaymentJobsScheduler.class).isEmpty());
            assertTrue(context.getBeansOfType(PaymentJobsConfig.class).isEmpty());
        });
    }

    @Test
    void explicitlyDisabledStaysOff() {
        runner.withPropertyValues("app.payments.jobs.enabled=false").run(context ->
                assertTrue(context.getBeansOfType(PaymentJobsScheduler.class).isEmpty()));
    }

    @Test
    void enabledAssemblesTheSchedulerWithTheDefaultsOfTheYaml() {
        runner.withPropertyValues("app.payments.jobs.enabled=true").withBean(MeterRegistry.class, SimpleMeterRegistry::new)
                .run(context -> {
                    assertNotNull(context.getBean(PaymentJobsScheduler.class));
                    assertNotNull(context.getBean(com.jclinical.payments.domain.jobs.PaymentJobsService.class));
                    assertEquals(120, context.getBean(com.jclinical.payments.domain.jobs.JobsSettings.class)
                            .expiryGrace().toSeconds());
                    assertTrue(context.getBean(MeterRegistry.class).find("payments.intents").gauges().size() > 0);
                });
    }

    @Test
    void withoutAMeterRegistryTheJobsStillRunWithLogAlertsOnly() {
        runner.withPropertyValues("app.payments.jobs.enabled=true").run(context -> {
            assertNotNull(context.getBean(PaymentJobsScheduler.class));
            assertNotSame(null, context.getBean(com.jclinical.payments.domain.jobs.PaymentJobsMonitor.class));
        });
    }

    @Test
    void anOrphanWindowThatCannotCoverThePeyTimeoutFailsTheStartup() {
        runner.withPropertyValues("app.payments.jobs.enabled=true", "app.payments.jobs.orphan-after=PT30S")
                .run(context -> assertTrue(context.getStartupFailure() != null));
    }

    @Test
    void enabledWithoutAPeyClientProviderFailsTheStartupInsteadOfRunningBlind() {
        new ApplicationContextRunner().withUserConfiguration(PaymentJobsConfig.class)
                .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
                .withBean(DomainEventPublisherPort.class, () -> mock(DomainEventPublisherPort.class))
                .withBean(ReviewCaseService.class, () -> mock(ReviewCaseService.class))
                .withBean(Atomic.class, () -> Atomic.NONE)
                .withPropertyValues("app.payments.jobs.enabled=true")
                .run(context -> assertTrue(context.getStartupFailure() != null));
    }
}
