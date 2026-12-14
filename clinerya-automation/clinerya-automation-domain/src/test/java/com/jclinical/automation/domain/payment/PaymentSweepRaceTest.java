package com.jclinical.automation.domain.payment;

import com.jclinical.automation.domain.model.AppointmentRequest;
import com.jclinical.automation.domain.model.AppointmentRequest.Status;
import com.jclinical.core.events.PaymentCodiIssuedEvent;
import org.junit.jupiter.api.RepeatedTest;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * IT-12 (vi): carrera de N hilos entre el barrido y la adopcion de {@code issued}: gana exactamente uno (I12). El
 * UPDATE del barrido y el CAS de la adopcion compiten por la misma fila; el perdedor no produce efectos. Aqui se
 * ejercita con un repositorio en memoria sincronizado (misma semantica que el WHERE de PostgreSQL); la version contra
 * PostgreSQL real queda sin ejecutar (no hay Docker).
 */
class PaymentSweepRaceTest {

    private static final int ADOPTERS = 6;

    @RepeatedTest(40)
    void exactlyOneOfTheSweepAndTheIssuedAdoptionWins() throws Exception {
        PaymentWorld w = new PaymentWorld();
        AppointmentRequest request = w.awaitingPayment();
        // justo pasado valid_until + M_barrido: ambos predicados se cumplen, solo uno puede ganar
        w.clock.set(request.validUntil().plus(PaymentWorld.SWEEP_MARGIN).plusSeconds(1));
        UUID intent = UUID.randomUUID();
        ExecutorService pool = Executors.newFixedThreadPool(ADOPTERS + 1);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger swept = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();
        futures.add(pool.submit(() -> {
            go.await();
            swept.addAndGet(w.sweeper.expireOverdue());
            return null;
        }));
        for (int i = 0; i < ADOPTERS; i++) {
            futures.add(pool.submit(() -> {
                go.await();
                w.service.onIssued(new PaymentCodiIssuedEvent(UUID.randomUUID(), w.clinicId, request.id(), intent, 1,
                        null, w.clock.instant()));
                return null;
            }));
        }
        go.countDown();
        for (Future<?> future : futures) {
            future.get(10, TimeUnit.SECONDS);
        }
        pool.shutdownNow();

        AppointmentRequest after = w.current(request.id());
        if (after.status() == Status.EXPIRED) {
            assertEquals(1, swept.get());
            assertTrue(!after.paymentEventAdopted(), "si el barrido gano, ninguna adopcion se aplico");
            assertEquals(PaymentWorld.HoldState.RELEASED, w.booking.stateOf(request.holdId()));
            assertEquals(ADOPTERS, w.alerts.lateIssued.size(), "cada issued tardio queda alertado");
        } else {
            assertEquals(Status.AWAITING_PAYMENT, after.status());
            assertEquals(0, swept.get(), "si la adopcion gano, el barrido no expiro nada");
            assertTrue(after.paymentEventAdopted());
            assertEquals(PaymentWorld.HoldState.ACTIVE, w.booking.stateOf(request.holdId()));
            assertTrue(w.alerts.lateIssued.isEmpty());
        }
    }

    @RepeatedTest(10)
    void theWindowMarginIsRespectedUnderConcurrencyBeforeTheSweepCutoff() throws Exception {
        PaymentWorld w = new PaymentWorld();
        AppointmentRequest request = w.awaitingPayment();
        w.clock.set(request.validUntil().plus(Duration.ofSeconds(30)));

        assertEquals(0, w.sweeper.expireOverdue());
        assertEquals(Status.AWAITING_PAYMENT, w.current(request.id()).status());
    }
}
