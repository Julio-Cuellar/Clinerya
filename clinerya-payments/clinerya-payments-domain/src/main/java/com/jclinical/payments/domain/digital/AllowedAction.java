package com.jclinical.payments.domain.digital;

/**
 * Acción que el servidor permite (o no) sobre un pago. El frontend solo pinta esto; la política vive en el servidor.
 * {@code kind}: RESEND_QR, REISSUE_QR, REISSUE_AFTER_UNKNOWN, CASE_RESOLVE, CASE_DISPOSITION o CASE_CLOSE_UNPAID.
 * {@code reason} es el motivo (código estable) cuando {@code enabled} es falso, p. ej. QR_EXPIRING.
 */
public record AllowedAction(String kind, boolean enabled, String reason) {
}
