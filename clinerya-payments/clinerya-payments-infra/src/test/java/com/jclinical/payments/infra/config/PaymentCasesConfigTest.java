package com.jclinical.payments.infra.config;

import com.jclinical.payments.domain.agenda.HoldStatus;
import org.junit.jupiter.api.Test;

import com.jclinical.payments.domain.review.CaseNotificationPort;
import com.jclinical.payments.domain.review.PaymentOutboxPort;
import com.jclinical.payments.domain.review.ReviewCaseService;

import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.mock;

class PaymentCasesConfigTest {

    @Test
    void parsesTheSettledEventTypesIgnoringBlanksAndSpaces() {
        assertEquals(Set.of("payment.completed", "payment.settled"),
                PaymentCasesConfig.parseTypes(" payment.completed , ,payment.settled,"));
    }

    @Test
    void withoutAnAgendaAdapterTheHoldIsUnknownNeverLost() {
        var port = new PaymentCasesConfig().unknownHoldReadPort();

        var view = port.find(UUID.randomUUID());

        assertEquals(HoldStatus.UNKNOWN, view.status());
        assertFalse(view.isLostAt(java.time.Instant.now()));
    }

    @Test
    void withoutANotificationAdapterCasesAreStillOpenedSilently() {
        CaseNotificationPort port = new PaymentCasesConfig().caseNotificationPort(emptyProvider());

        assertSame(CaseNotificationPort.NONE, port);
        port.caseOpened(UUID.randomUUID(), UUID.randomUUID(), com.jclinical.payments.domain.review.ReviewCaseType.DUPLICATE);
    }

    @Test
    void withTheNotificationsModuleACaseOpensAnInAppNotification() {
        var published = new java.util.ArrayList<com.jclinical.core.notifications.NotificationPublisherPort.NotificationCommand>();
        var publisher = (com.jclinical.core.notifications.NotificationPublisherPort) published::add;
        var provider = new org.springframework.beans.factory.support.DefaultListableBeanFactory();
        provider.registerSingleton("publisher", publisher);

        CaseNotificationPort port = new PaymentCasesConfig()
                .caseNotificationPort(provider.getBeanProvider(
                        com.jclinical.core.notifications.NotificationPublisherPort.class));
        port.caseOpened(UUID.randomUUID(), UUID.randomUUID(), com.jclinical.payments.domain.review.ReviewCaseType.DUPLICATE);

        assertEquals(1, published.size());
    }

    private static org.springframework.beans.factory.ObjectProvider<
            com.jclinical.core.notifications.NotificationPublisherPort> emptyProvider() {
        return new org.springframework.beans.factory.support.DefaultListableBeanFactory()
                .getBeanProvider(com.jclinical.core.notifications.NotificationPublisherPort.class);
    }

    @Test
    void theReviewCaseServiceIsAssembledFromThePorts() {
        var config = new PaymentCasesConfig();

        ReviewCaseService service = config.reviewCaseService(
                mock(com.jclinical.payments.domain.review.ReviewCasePort.class),
                mock(com.jclinical.payments.domain.intent.PaymentIntentPort.class),
                mock(com.jclinical.payments.domain.ledger.PaymentLedgerPort.class),
                mock(PaymentOutboxPort.class), CaseNotificationPort.NONE,
                com.jclinical.payments.domain.tx.Atomic.NONE);

        assertNotNull(service);
    }
}
