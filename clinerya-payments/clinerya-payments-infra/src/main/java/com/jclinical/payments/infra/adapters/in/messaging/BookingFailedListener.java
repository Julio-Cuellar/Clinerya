package com.jclinical.payments.infra.adapters.in.messaging;

import com.jclinical.core.events.AppointmentBookingFailedEvent;
import com.jclinical.payments.domain.review.BookingFailure;
import com.jclinical.payments.domain.review.ReviewCaseService;
import com.jclinical.payments.infra.config.PaymentsRabbitConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.util.Objects;

/**
 * B11 (D-3): consume {@code appointment.booking.failed} (publicado por Automation cuando un pago confirmado no
 * pudo convertirse en cita) y abre el caso de revision de Payments.
 *
 * <p><b>Transaccion y ACK:</b> el listener solo traduce y delega; {@link ReviewCaseService#onBookingFailed} abre el
 * caso, su bitacora, el aviso y el posible paso {@code PAID -> REVIEW_REQUIRED} dentro de una sola transaccion
 * ({@code Atomic}), de modo que el ACK de Rabbit ocurre despues del commit. Un error tecnico (intent inexistente,
 * conflicto de concurrencia, base de datos) se propaga: el contenedor reintenta 3 veces y despues el mensaje queda en
 * {@code domain.events.dlq} (nunca se descarta en silencio).
 *
 * <p><b>Idempotencia:</b> un mismo {@code eventId} o una reentrega no duplican nada. La unicidad la imponen los
 * indices {@code ux_payment_review_cases_transaction (transaction_id, case_type)} y
 * {@code ux_payment_review_cases_intent_type (intent_id, case_type)}; {@code openIfAbsent} usa
 * {@code ON CONFLICT DO NOTHING}, solo quien crea el caso escribe bitacora y aviso, y el estado del intent solo se
 * mueve si el caso se crea en esa llamada. Como {@code eventId} es el UUIDv5 de {@code (intentId, evento)}, un
 * {@code confirmed} duplicado llega con el mismo id y cae en la misma clave: por eso no se necesita una bandeja
 * (inbox) adicional.
 *
 * <p><b>Motivos:</b> Automation publica los rechazos de Agenda ({@code SLOT_TAKEN}, {@code START_IN_PAST},
 * {@code DOCTOR_INACTIVE}, {@code HOLD_RELEASED}, {@code HOLD_UNAVAILABLE}) y {@code REQUEST_NOT_BOOKABLE}. El
 * dominio de Payments usa {@code SLOT_LOST} para «otro ocupo el horario» (plan E8: es el unico motivo que mueve el
 * intent a revision), asi que {@code SLOT_TAKEN} se normaliza a {@code SLOT_LOST}; el resto pasa tal cual y abre un
 * caso {@code BOOKING_FAILED} sin tocar el estado. Un motivo vacio es un evento invalido: se rechaza
 * ({@link IllegalArgumentException}) y termina en la DLQ tras los reintentos.
 *
 * <p><b>Privacidad (I9):</b> el evento no trae datos personales y aqui solo se registra el nombre del evento, nunca su
 * cuerpo ni identificadores.
 */
@Component
public class BookingFailedListener {

    private static final Logger log = LoggerFactory.getLogger(BookingFailedListener.class);

    /** Motivo que publica Automation cuando Agenda informa que otro ocupo el horario. */
    static final String AGENDA_SLOT_TAKEN = "SLOT_TAKEN";

    private final ReviewCaseService reviewCases;

    public BookingFailedListener(ReviewCaseService reviewCases) {
        this.reviewCases = Objects.requireNonNull(reviewCases, "reviewCases");
    }

    /**
     * @param event {@code appointment.booking.failed}; {@code holdId} puede ser nulo si la solicitud no existe
     */
    @RabbitListener(queues = PaymentsRabbitConfig.BOOKING_FAILED_QUEUE,
            containerFactory = "domainEventListenerContainerFactory")
    public void onBookingFailed(AppointmentBookingFailedEvent event) {
        log.debug("appointment.booking.failed recibido");
        reviewCases.onBookingFailed(new BookingFailure(event.intentId(), event.holdId(), normalize(event.reason())));
    }

    private static String normalize(String reason) {
        return reason != null && AGENDA_SLOT_TAKEN.equalsIgnoreCase(reason.trim()) ? BookingFailure.SLOT_LOST : reason;
    }
}
