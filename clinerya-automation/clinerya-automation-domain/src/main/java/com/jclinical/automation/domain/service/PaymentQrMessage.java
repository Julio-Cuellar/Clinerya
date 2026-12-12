package com.jclinical.automation.domain.service;

import java.time.LocalDateTime;

/**
 * Texto del cobro CoDi que se le manda al paciente (A4b): monto en pesos, vigencia en hora de la clinica y el texto
 * del QR. Funciones puras, sin PII. El texto del QR es el medio de pago: se mete completo o no se manda (nunca se
 * trunca). Quien lo use no debe registrarlo en logs.
 */
public final class PaymentQrMessage {

    /** Tope de un texto de WhatsApp Cloud (Meta): un mensaje mas largo se recortaria y corromperia el codigo. */
    public static final int MAX_TEXT_LENGTH = 4096;

    private PaymentQrMessage() {
    }

    /**
     * @param amountCents centavos MXN (&gt; 0)
     * @param validUntil  fin de la vigencia en hora local de la clinica; {@code null} si se desconoce
     * @param qrPayload   texto del QR tal como lo devolvio Pey
     */
    public static String text(long amountCents, LocalDateTime validUntil, String qrPayload) {
        String validity = validUntil == null ? "" : " Está vigente hasta " + SlotLabel.of(validUntil)
                + " (hora de la clínica); después caduca y el horario se libera.";
        return "Para confirmar tu cita paga el anticipo de " + MoneyLabel.mxn(amountCents) + " con CoDi." + validity
                + "\n\nCódigo de cobro CoDi:\n" + qrPayload
                + "\n\nSi tu app bancaria no te deja usar este código, avísanos por aquí y te ayudamos.";
    }

    /**
     * Pie de foto de la imagen del QR (límite de Meta: 1024 caracteres). No lleva el texto del QR: la imagen ya es el
     * cobro. Sin PII.
     */
    public static String caption(long amountCents, LocalDateTime validUntil) {
        String validity = validUntil == null ? "" : " Está vigente hasta " + SlotLabel.of(validUntil)
                + " (hora de la clínica); después caduca y el horario se libera.";
        return "Para confirmar tu cita paga el anticipo de " + MoneyLabel.mxn(amountCents) + " con CoDi: escanea este "
                + "código QR desde tu app bancaria." + validity;
    }

    /** Mismo texto en una sola linea: los parametros de una plantilla de Meta no admiten saltos de linea. */
    public static String singleLine(String text) {
        return text.replaceAll("\\s+", " ").trim();
    }
}
