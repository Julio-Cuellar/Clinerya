package com.jclinical.payments.domain.testsupport;

import com.jclinical.payments.domain.review.ConfirmedPayment;
import com.jclinical.payments.domain.review.PaymentOutboxPort;

import java.util.ArrayList;
import java.util.List;

/** Outbox de prueba: guarda lo que se encoló y puede fallar a pedido. */
public class RecordingOutbox implements PaymentOutboxPort {

    public final List<ConfirmedPayment> confirmed = new ArrayList<>();
    public boolean failNext;

    @Override
    public void enqueueConfirmed(ConfirmedPayment event) {
        if (failNext) {
            failNext = false;
            throw new IllegalStateException("outbox no disponible");
        }
        confirmed.add(event);
    }
}
