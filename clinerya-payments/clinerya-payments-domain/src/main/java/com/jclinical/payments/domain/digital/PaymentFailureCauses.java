package com.jclinical.payments.domain.digital;

import java.util.Map;

/** Traduce códigos cerrados de emisión/evidencia a textos seguros y legibles. */
public final class PaymentFailureCauses {
    private static final Map<String, String> CAUSES = Map.ofEntries(
            Map.entry("PEY_BAD_REQUEST", "Pey rechazó la solicitud"),
            Map.entry("PEY_RATE_LIMITED", "Pey limitó las solicitudes"),
            Map.entry("PEY_SERVER_ERROR", "Pey reportó un error del servidor"),
            Map.entry("PEY_UNAUTHORIZED", "Pey rechazó la autenticación"),
            Map.entry("PEY_TIMEOUT", "Pey no respondió a tiempo"),
            Map.entry("PEY_IO_ERROR", "No se pudo completar la comunicación con Pey"),
            Map.entry("PEY_INTERRUPTED", "La consulta a Pey fue interrumpida"),
            Map.entry("PEY_UNREADABLE_2XX", "Pey respondió con datos incompletos"),
            Map.entry("PEY_OTHER_STATUS", "Pey respondió con un estado no esperado"),
            Map.entry("UNKNOWN_UNRESOLVED", "La emisión quedó sin confirmar; requiere conciliación"),
            Map.entry("ISSUING_ORPHANED", "La emisión se interrumpió y requiere conciliación"),
            Map.entry("ASSESSING_ORPHANED", "La evaluación se interrumpió antes de emitir"),
            Map.entry("ACCEPTANCE_DEADLINE_EXPIRED", "La solicitud ya no podía aceptarse a tiempo"),
            Map.entry("PEY_UNKNOWN", "Pey no confirmó el resultado"),
            Map.entry("PEY_REJECTED", "Pey rechazó la emisión"),
            Map.entry("RISK_REVIEW", "El pago requiere revisión antifraude"),
            Map.entry("RISK_BLOCKED", "La evaluación antifraude rechazó el pago"),
            Map.entry("ANTIFRAUD_ERROR", "No se pudo completar la evaluación antifraude"),
            Map.entry("PEY_ACCOUNT_NOT_CONFIGURED", "La cuenta de Pey no está configurada"),
            Map.entry("DEPOSIT_POLICY_MISSING", "No hay política de anticipo configurada"),
            Map.entry("AMOUNT_EXCEEDS_LIMIT", "El monto supera el límite permitido"),
            Map.entry("PUSH_PHONE_MISSING", "Falta el dato necesario para el canal de envío"),
            Map.entry("HOLD_EXPIRED", "La reserva de la cita venció"),
            Map.entry("HOLD_UNAVAILABLE", "No se pudo confirmar la reserva de la cita"),
            Map.entry("HOLD_RENEWAL_ERROR", "No se pudo renovar la reserva de la cita"),
            Map.entry("HOLD_TOO_SHORT", "La reserva no cubre la vigencia del pago"),
            Map.entry("INVALID_CHARGE_REQUEST", "La solicitud de emisión no es válida"),
            Map.entry("CHARGE_EXCEEDS_HOLD", "La vigencia del cobro supera la reserva de la cita"),
            Map.entry("LIVE_INTENT_EXISTS", "Ya existe un intento activo para la solicitud"),
            Map.entry("ATTEMPT_ALREADY_EXISTS", "El intento ya fue registrado"),
            Map.entry("INTENT_ID_IN_USE", "El identificador del intento ya está en uso"),
            Map.entry("INTENT_EXPIRED", "Venció la vigencia del pago"),
            Map.entry("PEY_CHARGE_NOT_FOUND", "Pey no encontró el cobro"),
            Map.entry("CHARGE_MISSING", "No hay referencia para consultar el cobro"),
            Map.entry("PAYMENT_EXPIRED", "El cobro venció sin pago"),
            Map.entry("CHARGE_CANCELLED_UNPAID", "El cobro se canceló sin pago"),
            Map.entry("CLOSE_INCONCLUSIVE", "No se pudo confirmar el cierre del cobro"),
            Map.entry("FRAUD_TIMEOUT", "La evaluación antifraude no respondió a tiempo"),
            Map.entry("FRAUD_REVIEW", "La evaluación antifraude marcó el pago para revisión"),
            Map.entry("FRAUD_BLOCK", "La evaluación antifraude bloqueó el pago"),
            Map.entry("NO_PRIMARY_TRANSACTION", "No se encontró una transacción primaria"),
            Map.entry("AMOUNT_MISMATCH", "El monto del pago no coincide con el esperado"),
            Map.entry("SLOT_LOST", "El horario de la cita ya no está disponible"),
            Map.entry("DUPLICATE", "El pago fue identificado como duplicado"),
            Map.entry("LATE", "El pago llegó fuera del plazo esperado"),
            Map.entry("LATE_CANCELLED", "El pago llegó después de cancelar la cita"),
            Map.entry("AMOUNT_UNKNOWN", "No se pudo determinar el monto pagado"),
            Map.entry("PAID_AT_UNKNOWN", "No se pudo determinar la fecha del pago"),
            Map.entry("CURRENCY_UNKNOWN", "No se pudo determinar la moneda del pago"));

    private PaymentFailureCauses() { }

    /** Devuelve texto para un código conocido, añadiendo HTTP solo cuando el mensaje aún no lo incluye. */
    public static String describe(String code, Integer httpStatus) {
        if (code == null || code.isBlank()) return null;
        String message = CAUSES.get(code);
        if (message == null) return "El pago requiere revisión";
        return httpStatus == null ? message : message + " (HTTP " + httpStatus + ")";
    }
}
