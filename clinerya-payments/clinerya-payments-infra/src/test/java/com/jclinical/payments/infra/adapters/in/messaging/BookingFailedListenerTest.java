package com.jclinical.payments.infra.adapters.in.messaging;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.jclinical.core.events.AppointmentBookingFailedEvent;
import com.jclinical.payments.domain.conflict.ConcurrentIntentChangeException;
import com.jclinical.payments.domain.conflict.IntentNotFoundException;
import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import com.jclinical.payments.domain.review.BookingFailure;
import com.jclinical.payments.domain.review.BookingFailureOutcome;
import com.jclinical.payments.domain.review.ReviewCaseService;
import com.jclinical.payments.infra.config.PaymentsRabbitConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * B11: el listener de {@code appointment.booking.failed} solo traduce el evento a {@link BookingFailure} y delega
 * en {@link ReviewCaseService#onBookingFailed} (que ya corre en una transaccion propia, es idempotente por
 * {@code (transaction_id, case_type)} / {@code (intent_id, case_type)} y no mueve nada en un replay). Sin broker.
 */
class BookingFailedListenerTest {

    private final ReviewCaseService service = mock(ReviewCaseService.class);
    private final BookingFailedListener listener = new BookingFailedListener(service);
    private final UUID clinic = UUID.randomUUID();
    private final UUID request = UUID.randomUUID();
    private final UUID intent = UUID.randomUUID();
    private final UUID hold = UUID.randomUUID();
    private final UUID eventId = UUID.randomUUID();

    private ListAppender<ILoggingEvent> logs;
    private Logger logger;

    @BeforeEach
    void captureLogs() {
        logger = (Logger) LoggerFactory.getLogger(BookingFailedListener.class);
        logger.setLevel(Level.TRACE);
        logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void releaseLogs() {
        logger.detachAppender(logs);
    }

    private AppointmentBookingFailedEvent event(UUID holdId, String reason) {
        return new AppointmentBookingFailedEvent(eventId, clinic, request, intent, 1, holdId, reason, Instant.now());
    }

    private BookingFailure delivered() {
        ArgumentCaptor<BookingFailure> captor = ArgumentCaptor.forClass(BookingFailure.class);
        verify(service).onBookingFailed(captor.capture());
        return captor.getValue();
    }

    @Test
    void theEventIsTranslatedIntoABookingFailureForTheIntent() {
        listener.onBookingFailed(event(hold, "START_IN_PAST"));

        assertEquals(new BookingFailure(intent, hold, "START_IN_PAST"), delivered());
    }

    @Test
    void theAgendaRejectionSlotTakenIsNormalizedToSlotLost() {
        listener.onBookingFailed(event(hold, "SLOT_TAKEN"));

        BookingFailure failure = delivered();
        assertEquals(BookingFailure.SLOT_LOST, failure.reason());
        assertTrue(failure.isSlotLost());
    }

    @ParameterizedTest
    @CsvSource({"DOCTOR_INACTIVE", "HOLD_RELEASED", "HOLD_UNAVAILABLE", "REQUEST_NOT_BOOKABLE"})
    void anyOtherReasonIsPassedThroughUnchangedAndIsNotSlotLost(String reason) {
        listener.onBookingFailed(event(hold, reason));

        BookingFailure failure = delivered();
        assertEquals(reason, failure.reason());
        assertFalse(failure.isSlotLost());
    }

    @Test
    void aMissingHoldIsAllowedWhenTheRequestIsUnknown() {
        listener.onBookingFailed(event(null, AppointmentBookingFailedEvent.REQUEST_NOT_BOOKABLE));

        assertEquals(new BookingFailure(intent, null, "REQUEST_NOT_BOOKABLE"), delivered());
    }

    @Test
    void aRedeliveryOfTheSameEventReachesTheServiceWithAnEqualFailureSoItsUniquenessKeepsOneCase() {
        UUID caseId = UUID.randomUUID();
        when(service.onBookingFailed(any()))
                .thenReturn(new BookingFailureOutcome(caseId, true, true))
                .thenReturn(new BookingFailureOutcome(caseId, false, false));

        listener.onBookingFailed(event(hold, "SLOT_TAKEN"));
        listener.onBookingFailed(event(hold, "SLOT_TAKEN"));

        ArgumentCaptor<BookingFailure> captor = ArgumentCaptor.forClass(BookingFailure.class);
        verify(service, times(2)).onBookingFailed(captor.capture());
        assertEquals(captor.getAllValues().get(0), captor.getAllValues().get(1));
    }

    @Test
    void anUnknownIntentFailsSoTheContainerRetriesAndThenDeadLetters() {
        IntentNotFoundException unknown = new IntentNotFoundException(intent);
        when(service.onBookingFailed(any())).thenThrow(unknown);

        assertSame(unknown, assertThrows(IntentNotFoundException.class,
                () -> listener.onBookingFailed(event(hold, "SLOT_TAKEN"))));
    }

    @Test
    void aLostRaceOnTheIntentFailsSoTheContainerRetries() {
        ConcurrentIntentChangeException conflict =
                new ConcurrentIntentChangeException(intent, PaymentIntentStatus.PAID, PaymentIntentStatus.CLOSED);
        when(service.onBookingFailed(any())).thenThrow(conflict);

        assertSame(conflict, assertThrows(ConcurrentIntentChangeException.class,
                () -> listener.onBookingFailed(event(hold, "SLOT_TAKEN"))));
    }

    @Test
    void anEventWithoutAReasonIsRejectedWithoutTouchingTheService() {
        assertThrows(IllegalArgumentException.class, () -> listener.onBookingFailed(event(hold, " ")));

        verifyNoInteractions(service);
    }

    @Test
    void theLogsNeverCarryIdentifiersOrTheBodyOfTheEvent() {
        listener.onBookingFailed(event(hold, "SLOT_TAKEN"));
        assertThrows(IllegalArgumentException.class, () -> listener.onBookingFailed(event(hold, null)));

        assertFalse(logs.list.isEmpty(), "se espera al menos un log de recepcion");
        for (ILoggingEvent line : logs.list) {
            String text = line.getFormattedMessage();
            for (UUID id : List.of(eventId, clinic, request, intent, hold)) {
                assertFalse(text.contains(id.toString()), "el log expone un identificador: " + text);
            }
            assertTrue(text.contains("appointment.booking.failed"));
        }
    }

    @Test
    void exactlyOneListenerIsDeclaredOnTheBookingFailedQueueWithTheRetryingContainer() {
        List<RabbitListener> declared = Arrays.stream(BookingFailedListener.class.getDeclaredMethods())
                .map(m -> m.getAnnotation(RabbitListener.class))
                .filter(a -> a != null)
                .toList();

        assertEquals(1, declared.size());
        assertEquals(List.of(PaymentsRabbitConfig.BOOKING_FAILED_QUEUE), Arrays.asList(declared.get(0).queues()));
        assertEquals("domainEventListenerContainerFactory", declared.get(0).containerFactory());
    }

    @Test
    void noListenerConsumesTheRetryRequestedQueueUntilB6bExists() {
        for (Method method : BookingFailedListener.class.getDeclaredMethods()) {
            RabbitListener annotation = method.getAnnotation(RabbitListener.class);
            if (annotation != null) {
                assertFalse(Arrays.asList(annotation.queues()).contains(PaymentsRabbitConfig.RETRY_REQUESTED_QUEUE));
            }
        }
    }
}
