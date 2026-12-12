package com.jclinical.payments.infra.adapters.out.notification;

import com.jclinical.core.notifications.NotificationPublisherPort;
import com.jclinical.core.notifications.NotificationPublisherPort.NotificationCommand;
import com.jclinical.payments.domain.review.CaseNotificationPort;
import com.jclinical.payments.domain.review.ReviewCaseType;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Avisa a la clínica, dentro de la aplicación, de que se abrió un caso de revisión de pago (H2).
 *
 * <p>El texto solo nombra el tipo de caso: nunca incluye teléfonos, nombres, montos ni identificadores.
 * El {@code sourceKey} es determinista por caso, así que republicar el mismo caso no duplica el aviso
 * (índice único {@code (clinic_id, source_module, source_key)}). Un fallo al publicar se registra y no
 * se propaga: el caso ya está abierto y no debe deshacerse por un aviso.
 */
public class InAppCaseNotificationAdapter implements CaseNotificationPort {

    static final String SOURCE_MODULE = "PAYMENTS";
    static final String ACTION_PATH = "/solicitudes-de-cita";

    private static final Logger log = LoggerFactory.getLogger(InAppCaseNotificationAdapter.class);

    private final NotificationPublisherPort publisher;

    public InAppCaseNotificationAdapter(NotificationPublisherPort publisher) {
        this.publisher = publisher;
    }

    @Override
    public void caseOpened(UUID clinicId, UUID caseId, ReviewCaseType type) {
        try {
            publisher.publish(new NotificationCommand(clinicId, SOURCE_MODULE, "PAYMENT_CASE_" + caseId,
                    severity(type), "Pago por revisar: " + subject(type), message(type), ACTION_PATH, null));
        } catch (RuntimeException e) {
            log.warn("No se pudo publicar el aviso del caso de pago {} ({}): {}", caseId, type, e.toString());
        }
    }

    private static String severity(ReviewCaseType type) {
        return switch (type) {
            case SLOT_LOST, AMOUNT_MISMATCH, FRAUD_BLOCK, FRAUD_REVIEW, FRAUD_TIMEOUT, LATE_CANCELLED -> "CRITICAL";
            default -> "WARNING";
        };
    }

    private static String subject(ReviewCaseType type) {
        return switch (type) {
            case SLOT_LOST -> "el horario ya no está disponible";
            case AMOUNT_MISMATCH -> "el monto no coincide";
            case DUPLICATE -> "pago duplicado";
            case LATE -> "pago fuera de vigencia";
            case LATE_CANCELLED -> "pago sobre una cita cancelada";
            case FRAUD_TIMEOUT -> "verificación pendiente";
            case FRAUD_REVIEW -> "verificación de seguridad";
            case FRAUD_BLOCK -> "pago bloqueado por seguridad";
            default -> "conciliación pendiente";
        };
    }

    private static String message(ReviewCaseType type) {
        return switch (type) {
            case SLOT_LOST -> "Se recibió un pago, pero el horario reservado ya no está disponible. "
                    + "Revisa la solicitud para reagendar al paciente o devolver el pago.";
            case AMOUNT_MISMATCH -> "Se recibió un pago con un monto distinto al solicitado. "
                    + "Revisa la solicitud antes de confirmar la cita.";
            case DUPLICATE -> "El paciente pagó más de una vez la misma solicitud. "
                    + "Revisa la solicitud para devolver el pago sobrante.";
            case LATE -> "Se recibió un pago después de la vigencia del cobro. "
                    + "Revisa la solicitud para decidir si se conserva la cita.";
            case LATE_CANCELLED -> "Se recibió un pago sobre una solicitud ya cancelada. "
                    + "Revisa la solicitud para devolver el pago.";
            case FRAUD_TIMEOUT -> "La verificación de seguridad de un pago no respondió a tiempo. "
                    + "Revisa la solicitud para resolverla manualmente.";
            case FRAUD_REVIEW -> "La verificación de seguridad pidió revisar un pago. "
                    + "Revisa la solicitud antes de confirmar la cita.";
            case FRAUD_BLOCK -> "La verificación de seguridad bloqueó un pago. "
                    + "Revisa la solicitud antes de continuar.";
            default -> "Hay un pago que no se pudo conciliar automáticamente. "
                    + "Revisa la solicitud para resolverlo.";
        };
    }
}
