package com.jclinical.core.events;

import java.time.Instant;
import java.util.UUID;

/**
 * {@code payment.codi.resend.requested} (Pagos digitales, fase 2): el personal con permiso de contabilidad pidio
 * reenviar al paciente el QR <b>vigente</b> de un intent {@code ISSUED}. No crea cargos ni QR nuevos.
 * Productor: Payments, en la misma transaccion que registra la accion {@code REQUESTED}. Consumidor: Automation,
 * que reutiliza el mensaje de QR (tipo {@code QR_RESEND}) y responde con {@link PaymentStaffActionProcessedEvent}.
 * <p>
 * Sin PII (I9): solo ids. Entrega al-menos-una-vez: el consumidor deduplica por {@code eventId}, determinista por
 * {@code actionId}. Fechas en UTC.
 *
 * @param eventId id unico del evento (llave del inbox del consumidor); determinista por accion
 * @param clinicId clinica del intent (el consumidor ignora un evento cuyo intent no sea de esta clinica)
 * @param requestId solicitud de cita de Automation
 * @param intentId intent de Payments cuyo QR se reenvia
 * @param actionId accion del personal ({@code payment_staff_actions.id}) a la que responde el resultado
 * @param qrExpiresAt vencimiento del QR conocido al pedir el reenvio (UTC); el consumidor lo revalida
 */
public record PaymentQrResendRequestedEvent(
        UUID eventId,
        UUID clinicId,
        UUID requestId,
        UUID intentId,
        UUID actionId,
        Instant qrExpiresAt,
        Instant occurredAt
) {}
