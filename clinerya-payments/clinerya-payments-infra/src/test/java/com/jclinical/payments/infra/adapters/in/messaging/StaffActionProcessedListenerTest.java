package com.jclinical.payments.infra.adapters.in.messaging;

import com.jclinical.core.events.PaymentStaffActionProcessedEvent;
import com.jclinical.payments.domain.digital.PaymentStaffAction;
import com.jclinical.payments.domain.digital.PaymentStaffActionStore;
import com.jclinical.payments.domain.tx.Atomic;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

class StaffActionProcessedListenerTest {
    @Test void mapsEnqueuedToCompletedAndOtherOutcomesToRejectedByClinicAndAction() {
        PaymentStaffActionStore store = mock(PaymentStaffActionStore.class);
        UUID clinic = UUID.randomUUID(), action = UUID.randomUUID(), intent = UUID.randomUUID();
        var listener = new StaffActionProcessedListener(store, Atomic.NONE);
        listener.onProcessed(new PaymentStaffActionProcessedEvent(UUID.randomUUID(), clinic, intent, action,
                PaymentStaffActionProcessedEvent.ENQUEUED, Instant.now()));
        verify(store).markProcessed(eq(clinic), eq(action), eq(PaymentStaffAction.Status.COMPLETED),
                eq(PaymentStaffActionProcessedEvent.ENQUEUED), any());
        listener.onProcessed(new PaymentStaffActionProcessedEvent(UUID.randomUUID(), clinic, intent, action,
                PaymentStaffActionProcessedEvent.QR_EXPIRING, Instant.now()));
        verify(store).markProcessed(eq(clinic), eq(action), eq(PaymentStaffAction.Status.REJECTED),
                eq(PaymentStaffActionProcessedEvent.QR_EXPIRING), any());
        assertDoesNotThrow(() -> listener.onProcessed(null));
    }
}
