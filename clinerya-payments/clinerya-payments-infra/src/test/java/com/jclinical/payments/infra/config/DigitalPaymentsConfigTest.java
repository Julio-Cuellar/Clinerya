package com.jclinical.payments.infra.config;

import com.jclinical.core.payments.PaymentMessageLogPort;
import com.jclinical.payments.domain.digital.DigitalPaymentsPermissionPort;
import com.jclinical.payments.domain.digital.DigitalPaymentsReadPort;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertNotNull;

class DigitalPaymentsConfigTest {
    @Test
    void buildsQueryWithOptionalMessagePortAbsentOrPresent() {
        DigitalPaymentsConfig config = new DigitalPaymentsConfig();
        DigitalPaymentsReadPort reader = new NoOpReader();
        DigitalPaymentsPermissionPort permissions = new NoOpPermissions();
        StaticListableBeanFactory factory = new StaticListableBeanFactory();
        assertNotNull(config.digitalPaymentsQueryService(reader, permissions,
                factory.getBeanProvider(PaymentMessageLogPort.class)));
        factory.addBean("paymentMessageLogPort", PaymentMessageLogPort.NONE);
        assertNotNull(config.digitalPaymentsQueryService(reader, permissions,
                factory.getBeanProvider(PaymentMessageLogPort.class)));
    }

    private static final class NoOpReader implements DigitalPaymentsReadPort {
        @Override public com.jclinical.payments.domain.digital.DigitalPaymentsPage list(UUID clinicId, com.jclinical.payments.domain.digital.DigitalPaymentsFilter filter) { return null; }
        @Override public com.jclinical.payments.domain.digital.DigitalPaymentsSummary summary(UUID clinicId) { return null; }
        @Override public java.util.Optional<com.jclinical.payments.domain.digital.DigitalPaymentDetailData> detail(UUID clinicId, UUID intentId) { return java.util.Optional.empty(); }
    }
    private static final class NoOpPermissions implements DigitalPaymentsPermissionPort {
        @Override public boolean canView(UUID userId, UUID clinicId) { return false; }
        @Override public boolean canManage(UUID userId, UUID clinicId) { return false; }
    }
}
