package com.jclinical.payments.infra.config;

import com.jclinical.payments.domain.agenda.HoldStatus;
import org.junit.jupiter.api.Test;

import com.jclinical.payments.domain.review.CaseNotificationPort;
import com.jclinical.payments.domain.review.ConfirmedPayment;
import com.jclinical.payments.domain.review.PaymentOutboxPort;
import com.jclinical.payments.domain.review.ReviewCaseService;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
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
    void withoutAnOutboxAdapterConfirmingFailsLoudlyInsteadOfLosingTheEvent() {
        PaymentOutboxPort outbox = new PaymentCasesConfig().unavailablePaymentOutbox();
        var event = new ConfirmedPayment(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 1,
                15_000L, "MXN", Instant.parse("2026-12-14T15:00:00Z"), "tx_1", true);

        IllegalStateException error = assertThrows(IllegalStateException.class, () -> outbox.enqueueConfirmed(event));

        assertFalse(error.getMessage().contains("tx_1"), "el mensaje no lleva datos del pago");
    }

    @Test
    void withoutANotificationAdapterCasesAreStillOpenedSilently() {
        CaseNotificationPort port = new PaymentCasesConfig().noopCaseNotificationPort();

        port.caseOpened(UUID.randomUUID(), UUID.randomUUID(), com.jclinical.payments.domain.review.ReviewCaseType.DUPLICATE);
    }

    @Test
    void theReviewCaseServiceIsAssembledFromThePorts() {
        var config = new PaymentCasesConfig();

        ReviewCaseService service = config.reviewCaseService(
                mock(com.jclinical.payments.domain.review.ReviewCasePort.class),
                mock(com.jclinical.payments.domain.intent.PaymentIntentPort.class),
                mock(com.jclinical.payments.domain.ledger.PaymentLedgerPort.class),
                config.unavailablePaymentOutbox(), config.noopCaseNotificationPort(),
                com.jclinical.payments.domain.tx.Atomic.NONE);

        assertNotNull(service);
    }
}
