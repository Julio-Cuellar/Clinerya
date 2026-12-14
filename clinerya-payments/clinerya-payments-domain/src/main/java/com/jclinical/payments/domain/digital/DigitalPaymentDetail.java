package com.jclinical.payments.domain.digital;

import java.util.List;

/**
 * Detalle completo: la fila, la causa legible del error, la línea de tiempo fusionada (base + mensajes de Automation, en
 * orden ascendente) y las acciones permitidas. {@code messagesAvailable} es falso si Automation no está disponible.
 */
public record DigitalPaymentDetail(DigitalPaymentRow row, String maskedChargeRef, String errorSummary, boolean messagesAvailable,
                                   List<TimelineEntry> timeline, List<AllowedAction> allowedActions) {
    public DigitalPaymentDetail {
        timeline = List.copyOf(timeline);
        allowedActions = List.copyOf(allowedActions);
    }
}
