package com.jclinical.payments.domain.digital;

import java.util.List;

/**
 * Detalle leído de la base (sin mensajes de Automation). {@code maskedChargeRef} es {@code ••••} + los últimos 4 caracteres
 * del chargeId, o {@code null}. {@code timeline} viene en orden ascendente por instante.
 */
public record DigitalPaymentDetailData(DigitalPaymentRow row, String maskedChargeRef, List<TimelineEntry> timeline) {
    public DigitalPaymentDetailData {
        timeline = List.copyOf(timeline);
    }
}
