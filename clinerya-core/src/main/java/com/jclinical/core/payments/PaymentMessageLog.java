package com.jclinical.core.payments;

import java.time.Instant;
import java.util.UUID;

/**
 * Registro, SIN datos personales, de un mensaje al paciente relacionado con un pago digital (CLINYA-3 Pagos digitales).
 * No contiene teléfono, cuerpo del mensaje ni texto crudo de error: solo códigos normalizados.
 *
 * @param messageId      id del mensaje en la cola de salida de Automation
 * @param kind           {@code QR}, {@code QR_RESEND}, {@code PROGRESS}, {@code NOTICE} o {@code UNKNOWN}
 * @param status         estado de la cola: {@code PENDING}, {@code SENDING}, {@code SENT}, {@code FAILED} o {@code CANCELLED}
 * @param failureCode    {@code TEMPLATE_MISSING}, {@code PROGRESS_EXPIRED}, {@code QR_EXPIRING}, {@code CHANNEL_ERROR} o {@code null}
 * @param viaTemplate    {@code true} si salió como plantilla aprobada (fuera de la ventana de 24 h)
 * @param attempts       intentos de envío realizados
 * @param createdAt      instante UTC de encolado
 * @param sentAt         instante UTC de envío, o {@code null}
 */
public record PaymentMessageLog(UUID messageId, String kind, String status, String failureCode, boolean viaTemplate,
                                int attempts, Instant createdAt, Instant sentAt) {
}
