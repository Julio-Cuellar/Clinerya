package com.jclinical.payments.domain.digital;

import com.jclinical.payments.domain.intent.PaymentIntentStatus;

import java.time.Duration;
import java.util.Map;

/**
 * Contadores de UNA clínica (jamás globales: un número global revelaría el volumen de otras clínicas).
 * {@code readyJobs}/{@code inFlightJobs} son jobs de emisión de la clínica; {@code oldestReadyAge} es cero si no hay.
 */
public record DigitalPaymentsSummary(Map<PaymentIntentStatus, Long> byStatus, long readyJobs, long inFlightJobs,
                                     Duration oldestReadyAge, long openCases) {
    public DigitalPaymentsSummary {
        byStatus = Map.copyOf(byStatus);
    }
}
