package com.jclinical.payments.infra.adapters.in.messaging;

import com.jclinical.core.events.PaymentRetryRequestedEvent;
import com.jclinical.payments.domain.issuance.CodiIssuanceService;
import com.jclinical.payments.domain.issuance.IssuanceCommand;
import com.jclinical.payments.domain.issuance.IssuanceKind;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/** B6b: el comando {@code payment.retry.requested} usa el {@code intentId} y el numero de intento que impone Automation. */
class RetryRequestedListenerTest {

    private final CodiIssuanceService service = mock(CodiIssuanceService.class);
    private final RetryRequestedListener listener = new RetryRequestedListener(service);

    @Test
    void translatesTheCommandKeepingTheImposedIntentIdAndAttempt() {
        UUID command = UUID.randomUUID();
        UUID clinic = UUID.randomUUID();
        UUID request = UUID.randomUUID();
        UUID intent = UUID.randomUUID();
        UUID hold = UUID.randomUUID();
        UUID doctor = UUID.randomUUID();
        Instant validUntil = Instant.parse("2026-12-14T16:30:00Z");

        listener.onRetryRequested(new PaymentRetryRequestedEvent(command, clinic, request, intent, hold, doctor, 3,
                20_000L, validUntil, Instant.parse("2026-12-14T16:00:00Z")));

        ArgumentCaptor<IssuanceCommand> captor = ArgumentCaptor.forClass(IssuanceCommand.class);
        verify(service).handle(captor.capture());
        IssuanceCommand sent = captor.getValue();
        assertEquals(IssuanceKind.RETRY_REQUESTED, sent.kind());
        assertEquals(command, sent.commandId());
        assertEquals(intent, sent.intentId());
        assertEquals(3, sent.attemptNumber());
        assertEquals(20_000L, sent.depositCents());
        assertEquals(hold, sent.holdId());
        assertEquals(doctor, sent.doctorStaffId());
        assertEquals(validUntil, sent.validUntil());
    }

    @Test
    void anIncompleteCommandIsRejectedLoudlySoItEndsInTheDeadLetterQueue() {
        assertThrows(RuntimeException.class, () -> listener.onRetryRequested(new PaymentRetryRequestedEvent(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), null, UUID.randomUUID(), 2,
                20_000L, Instant.now(), Instant.now())));
        assertThrows(RuntimeException.class, () -> listener.onRetryRequested(new PaymentRetryRequestedEvent(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), 2, 0L, Instant.now(), Instant.now())));
        assertThrows(RuntimeException.class, () -> listener.onRetryRequested(new PaymentRetryRequestedEvent(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), 0, 20_000L, Instant.now(), Instant.now())));
        assertThrows(RuntimeException.class, () -> listener.onRetryRequested(new PaymentRetryRequestedEvent(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), 2, 20_000L, null, Instant.now())));
        assertThrows(RuntimeException.class, () -> listener.onRetryRequested(null));

        verify(service, never()).handle(any());
    }
}
