package com.jclinical.automation.domain.payment;

import com.jclinical.automation.domain.model.AppointmentRequest;
import com.jclinical.automation.domain.model.AppointmentRequest.Status;
import com.jclinical.automation.domain.model.PatientNotification;
import com.jclinical.automation.domain.payment.PaymentWorld.QrNotDelivered;
import com.jclinical.automation.domain.ports.out.PaymentEventAlertsPort.QrFailure;
import com.jclinical.automation.domain.service.PaymentEventService;
import com.jclinical.automation.domain.service.PaymentWindowPolicy;
import com.jclinical.core.events.PaymentCodiConfirmedEvent;
import com.jclinical.core.events.PaymentCodiIssuedEvent;
import com.jclinical.core.events.PaymentCodiSuspendedEvent;
import com.jclinical.core.payments.PaymentQr;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A4b (CLINYA-79): al procesar {@code payment.codi.issued} Automation lee el QR por el puerto de {@code clinerya-core}
 * y se lo entrega al paciente por la cola de WhatsApp. Misma guarda de intent/intento vigente que A4, mismo inbox para
 * el replay, y nunca PII ni texto del QR en las alertas.
 */
class PaymentQrDeliveryTest {

    private static final String QR_TEXT = "0002010102122653codi-qr-0123456789ABCDEF";

    private PaymentWorld w;
    private PaymentEventService service;
    private AppointmentRequest request;
    private final UUID intent1 = UUID.randomUUID();
    private final UUID intent2 = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        w = new PaymentWorld();
        service = w.service;
        request = w.awaitingPayment();
    }

    private PaymentCodiIssuedEvent issued(UUID intentId, int attempt) {
        return new PaymentCodiIssuedEvent(UUID.randomUUID(), w.clinicId, request.id(), intentId, attempt,
                w.clock.instant().plus(Duration.ofMinutes(20)), w.clock.instant());
    }

    private PaymentQr qr(UUID intentId, int attempt, long cents, Instant expiresAt) {
        return new PaymentQr(intentId, attempt, QR_TEXT, expiresAt, cents);
    }

    private void stored(PaymentQr qr) {
        w.qrs.put(w.clinicId, qr);
    }

    private PatientNotification onlySent() {
        assertEquals(1, w.outbound.sent.size(), "debia haber exactamente un mensaje al paciente");
        return w.outbound.sent.get(0);
    }

    // ---- imagen del QR --------------------------------------------------------------------------

    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 5, 6, 7};

    @Test
    void aQrWithImageIsSentAsAnImageWithACaptionAndKeepsTheFullTextAsFallback() {
        stored(new PaymentQr(intent1, 1, QR_TEXT, w.clock.instant().plus(Duration.ofMinutes(20)), 50_000L, PNG));

        service.onIssued(issued(intent1, 1));

        PatientNotification message = onlySent();
        assertTrue(message.reply().hasImage());
        org.junit.jupiter.api.Assertions.assertArrayEquals(PNG, message.reply().imagePng());
        String caption = message.reply().imageCaption();
        assertTrue(caption.contains("$500.00"), caption);
        assertTrue(caption.contains("hora de la clínica"), caption);
        assertFalse(caption.contains(QR_TEXT), "el pie de foto no repite el texto del QR");
        assertTrue(message.reply().text().contains(QR_TEXT), "el respaldo en texto lleva el cobro completo");
        assertEquals(1, message.templateParameters().size());
        assertTrue(message.templateParameters().get(0).contains(QR_TEXT));
        assertEquals("QR", message.paymentMessageKind());
    }

    @Test
    void aQrWithoutImageKeepsSendingTheTextOnly() {
        stored(qr(intent1, 1, 50_000L, w.clock.instant().plus(Duration.ofMinutes(20))));

        service.onIssued(issued(intent1, 1));

        assertFalse(onlySent().reply().hasImage());
    }

    // ---- camino feliz ---------------------------------------------------------------------------

    @Test
    void anAppliedIssuedSendsTheQrToThePatientWithAmountValidityAndTheQrText() {
        stored(qr(intent1, 1, 50_000L, w.clock.instant().plus(Duration.ofMinutes(20))));

        service.onIssued(issued(intent1, 1));

        PatientNotification message = onlySent();
        assertEquals(w.clinicId, message.clinicId());
        assertEquals(request.patientPhone(), message.phone());
        String text = message.reply().text();
        assertTrue(text.contains("$500.00"), text);
        assertTrue(text.contains("Lun 14/12 15:20"), text);
        assertTrue(text.contains(QR_TEXT), text);
        assertTrue(message.reply().options().isEmpty());
        assertEquals(1, w.qrs.lookups.size());
        assertEquals(intent1, w.qrs.lookups.get(0).intentId());
        assertEquals(w.clinicId, w.qrs.lookups.get(0).clinicId());
    }

    @Test
    void theValidityIsShownInTheClinicLocalTimeNotUtc() {
        Clock mexico = Clock.fixed(w.clock.instant(), ZoneId.of("America/Mexico_City"));
        PaymentEventService local = new PaymentEventService(w.requests, w.inbox, w.booking, w.events::publish, w.outbound,
                w.alerts, w.qrs, new PaymentWindowPolicy(PaymentWorld.WINDOW, PaymentWorld.SWEEP_MARGIN, Duration.ofMinutes(1)),
                mexico);
        stored(qr(intent1, 1, 50_000L, w.clock.instant().plus(Duration.ofMinutes(20))));

        local.onIssued(issued(intent1, 1));

        // 15:20 UTC = 09:20 en Ciudad de Mexico (UTC-6 en diciembre)
        assertTrue(onlySent().reply().text().contains("Lun 14/12 09:20"), onlySent().reply().text());
    }

    @Test
    void whenTheQrHasNoExpiryTheEventExpiryIsUsed() {
        stored(qr(intent1, 1, 12_345L, null));

        service.onIssued(issued(intent1, 1));

        String text = onlySent().reply().text();
        assertTrue(text.contains("$123.45"), text);
        assertTrue(text.contains("Lun 14/12 15:20"), text);
    }

    @Test
    void theTemplateFallbackParameterIsASingleLineBecauseMetaRejectsNewlinesInParameters() {
        stored(qr(intent1, 1, 50_000L, w.clock.instant().plus(Duration.ofMinutes(20))));

        service.onIssued(issued(intent1, 1));

        PatientNotification message = onlySent();
        assertEquals(1, message.templateParameters().size());
        String parameter = message.templateParameters().get(0);
        assertFalse(parameter.contains("\n"), parameter);
        assertTrue(parameter.contains(QR_TEXT) && parameter.contains("$500.00"), parameter);
        assertNull(message.templateName());
    }

    @Test
    void aRetryAttemptDeliversItsOwnQr() {
        service.onIssued(issued(intent1, 1));
        stored(qr(intent2, 2, 50_000L, w.clock.instant().plus(Duration.ofMinutes(20))));
        w.outbound.sent.clear();

        service.onIssued(issued(intent2, 2));

        assertEquals(1, w.outbound.sent.size());
        assertEquals(intent2, w.qrs.lookups.get(w.qrs.lookups.size() - 1).intentId());
    }

    // ---- idempotencia y guardas -------------------------------------------------------------------

    @Test
    void replayingTheSameIssuedEventDoesNotResendOrReadTheQrAgain() {
        stored(qr(intent1, 1, 50_000L, w.clock.instant().plus(Duration.ofMinutes(20))));
        PaymentCodiIssuedEvent event = issued(intent1, 1);

        service.onIssued(event);
        service.onIssued(event);

        assertEquals(1, w.outbound.sent.size());
        assertEquals(1, w.qrs.lookups.size());
    }

    @Test
    void anObsoleteIssuedWithALowerAttemptIsANoOpWithoutReadingTheQr() {
        stored(qr(intent2, 2, 50_000L, w.clock.instant().plus(Duration.ofMinutes(20))));
        service.onIssued(issued(intent2, 2));
        w.outbound.sent.clear();
        w.qrs.lookups.clear();
        stored(qr(intent1, 1, 50_000L, w.clock.instant().plus(Duration.ofMinutes(20))));

        service.onIssued(issued(intent1, 1));

        assertTrue(w.outbound.sent.isEmpty());
        assertTrue(w.qrs.lookups.isEmpty());
        assertTrue(w.alerts.qrNotDelivered.isEmpty());
        assertEquals(intent2, w.current(request.id()).activeIntentId());
    }

    @Test
    void sameAttemptWithAnotherIntentIsANoOpWithoutReadingTheQr() {
        service.onIssued(issued(intent1, 1));
        w.outbound.sent.clear();
        w.qrs.lookups.clear();
        stored(qr(intent2, 1, 50_000L, w.clock.instant().plus(Duration.ofMinutes(20))));

        service.onIssued(issued(intent2, 1));

        assertTrue(w.outbound.sent.isEmpty());
        assertTrue(w.qrs.lookups.isEmpty());
    }

    @Test
    void anIssuedForARequestOutsideAwaitingPaymentSendsNothing() {
        w.requests.byId.put(request.id(), w.current(request.id()).paymentFailed(0));
        stored(qr(intent1, 1, 50_000L, w.clock.instant().plus(Duration.ofMinutes(20))));

        service.onIssued(issued(intent1, 1));

        assertTrue(w.outbound.sent.isEmpty());
        assertTrue(w.qrs.lookups.isEmpty());
    }

    @Test
    void aLateIssuedOnATerminalRequestKeepsItsExistingAlertAndSendsNoQr() {
        w.requests.byId.put(request.id(), w.current(request.id()).expired());
        stored(qr(intent1, 1, 50_000L, w.clock.instant().plus(Duration.ofMinutes(20))));

        service.onIssued(issued(intent1, 1));

        assertEquals(1, w.alerts.lateIssued.size());
        assertTrue(w.outbound.sent.isEmpty());
        assertTrue(w.qrs.lookups.isEmpty());
    }

    // ---- sin QR entregable ------------------------------------------------------------------------

    @Test
    void withoutAQrTheMessageIsNotSentAndAnAlertWithOnlyIdsIsRaised() {
        service.onIssued(issued(intent1, 1));

        assertTrue(w.outbound.sent.isEmpty());
        assertEquals(1, w.alerts.qrNotDelivered.size());
        QrNotDelivered alert = w.alerts.qrNotDelivered.get(0);
        assertEquals(new QrNotDelivered(w.clinicId, request.id(), intent1, 1, QrFailure.NOT_FOUND), alert);
        // el intento si queda adoptado: la solicitud no se barre y el caso lo resuelve la clinica
        assertTrue(w.current(request.id()).paymentEventAdopted());
        assertFalse(alert.toString().contains(request.patientPhone()));
    }

    @Test
    void aQrOfAnotherAttemptIsNeverSent() {
        stored(qr(intent1, 2, 50_000L, w.clock.instant().plus(Duration.ofMinutes(20))));

        service.onIssued(issued(intent1, 1));

        assertTrue(w.outbound.sent.isEmpty());
        assertEquals(QrFailure.ATTEMPT_MISMATCH, w.alerts.qrNotDelivered.get(0).reason());
    }

    @Test
    void anAlreadyExpiredQrIsNeverSent() {
        stored(qr(intent1, 1, 50_000L, w.clock.instant()));

        service.onIssued(issued(intent1, 1));

        assertTrue(w.outbound.sent.isEmpty());
        assertEquals(QrFailure.EXPIRED, w.alerts.qrNotDelivered.get(0).reason());
    }

    @Test
    void aQrTooLongForOneWhatsAppTextIsNeverTruncatedOrSent() {
        stored(new PaymentQr(intent1, 1, "Q".repeat(4000), w.clock.instant().plus(Duration.ofMinutes(20)), 50_000L));

        service.onIssued(issued(intent1, 1));

        assertTrue(w.outbound.sent.isEmpty());
        assertEquals(QrFailure.TOO_LONG, w.alerts.qrNotDelivered.get(0).reason());
    }

    @Test
    void theQrPortIsAskedWithTheEventClinicSoAnotherClinicsQrIsNotFound() {
        w.qrs.put(UUID.randomUUID(), qr(intent1, 1, 50_000L, w.clock.instant().plus(Duration.ofMinutes(20))));

        service.onIssued(issued(intent1, 1));

        assertTrue(w.outbound.sent.isEmpty());
        assertEquals(QrFailure.NOT_FOUND, w.alerts.qrNotDelivered.get(0).reason());
    }

    // ---- atomicidad -------------------------------------------------------------------------------

    @Test
    void ifTheQueueFailsEverythingRollsBackSoTheRedeliverySendsTheQr() {
        stored(qr(intent1, 1, 50_000L, w.clock.instant().plus(Duration.ofMinutes(20))));
        PaymentCodiIssuedEvent event = issued(intent1, 1);
        w.outbound.failNext = new IllegalStateException("cola caida");

        assertThrows(IllegalStateException.class, () -> w.tx(() -> service.onIssued(event)));
        assertNull(w.current(request.id()).activeIntentId());
        assertTrue(w.outbound.sent.isEmpty());

        w.tx(() -> service.onIssued(event));

        assertEquals(1, w.outbound.sent.size());
    }

    // ---- lo que no cambia --------------------------------------------------------------------------

    @Test
    void suspendedKeepsItsVerificationMessageAndNeverReadsTheQr() {
        stored(qr(intent1, 1, 50_000L, w.clock.instant().plus(Duration.ofMinutes(20))));

        service.onSuspended(new PaymentCodiSuspendedEvent(UUID.randomUUID(), w.clinicId, request.id(), intent1, 1, "UNKNOWN",
                w.clock.instant()));

        assertEquals(1, w.outbound.sent.size());
        assertTrue(w.outbound.sent.get(0).reply().text().contains("verificando"));
        assertFalse(w.outbound.sent.get(0).reply().text().contains(QR_TEXT));
        assertTrue(w.qrs.lookups.isEmpty());
    }

    @Test
    void confirmedNeverReadsTheQr() {
        service.onIssued(issued(intent1, 1));
        w.qrs.lookups.clear();

        service.onConfirmed(new PaymentCodiConfirmedEvent(UUID.randomUUID(), w.clinicId, request.id(), intent1, 1,
                PaymentWorld.DEPOSIT, w.clock.instant(), w.clock.instant()));

        assertEquals(Status.BOOKED, w.current(request.id()).status());
        assertTrue(w.qrs.lookups.isEmpty());
    }
}
