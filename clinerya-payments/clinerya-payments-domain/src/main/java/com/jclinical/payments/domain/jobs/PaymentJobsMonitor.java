package com.jclinical.payments.domain.jobs;

import com.jclinical.payments.domain.intent.PaymentIntentStatus;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

/**
 * Salida de metricas y alertas de B12. Las implementaciones no deben recibir ni escribir datos del pago: solo
 * contadores, estados y antiguedades (sin PII ni {@code chargeId}).
 */
public interface PaymentJobsMonitor {

    /** Suma {@code amount} al contador. */
    void count(JobMetric metric, long amount);

    /** Publica intents por estado y antiguedad maxima de cada uno (medida con {@code now}). */
    void snapshot(Map<PaymentIntentStatus, StatusStat> stats, Instant now);

    /**
     * Un estado supera su umbral. Se repite en cada ejecucion mientras persista.
     *
     * @param inStatus intents que hay en ese estado
     * @param oldestAge antiguedad del mas antiguo
     */
    void alert(JobAlert alert, long inStatus, Duration oldestAge);
}
