package com.jclinical.payments.domain.jobs;

import com.jclinical.payments.domain.pey.PeyChargeMode;

import java.time.Duration;
import java.util.Objects;

/**
 * Plazos y lotes de los jobs de B12 (CLINYA-78). Todas las duraciones se miden contra el reloj de la aplicacion
 * (UTC) y se comparan de forma <b>estricta</b> ({@code edad > plazo}): un intent con exactamente la edad del plazo
 * todavia no vence.
 *
 * @param orphanAfter edad ({@code updated_at}) a partir de la cual un intent en {@code ASSESSING}/{@code ISSUING}
 *        se considera huerfano tras una caida (§4, F-05). Debe ser mayor que el timeout de {@code renewHold} mas el
 *        timeout total de {@code PeyClient} mas un margen
 * @param fraudAlertAfter antiguedad de {@code RISK_PENDING} que dispara la alerta (D-7: 5 min)
 * @param fraudTimeoutAfter antiguedad de {@code RISK_PENDING} sin {@code completed} que abre {@code FRAUD_TIMEOUT}
 *        (R-04c, «X min»)
 * @param expiryGrace gracia sobre {@code expires_at} antes de expirar un {@code ISSUED} (I12; valor inicial 120 s). Es
 *        margen operativo: la autoridad temporal es {@code paidAt}
 * @param closeAfter espera, desde que el intent paso a {@code EXPIRED}/{@code CANCELLED}, antes de intentar cerrarlo
 *        (da tiempo a un webhook retrasado: {@code EXPIRED → RISK_PENDING})
 * @param closeGiveUpAfter si el cierre sigue sin ser concluyente tras este tiempo, pasa a revision manual (§4)
 * @param unknownAlertAfter antiguedad de {@code UNKNOWN} que dispara la alerta
 * @param unknownReviewAfter plazo sin webhook tras el cual un {@code UNKNOWN} pasa a revision manual. Debe superar la
 *        vigencia maxima de un QR en Pey: antes de eso el cobro aun podria pagarse
 * @param batchSize maximo de intents por etapa y por ejecucion (sin consulta a Pey)
 * @param lookupBatchSize maximo de consultas {@code getCharge} por etapa y por ejecucion (limita la carga sobre Pey)
 * @param qrEventType tipo de evento de la bandeja con el que se registra un pago de un cobro QR recuperado
 * @param pushEventType idem para un cobro push
 */
public record JobsSettings(Duration orphanAfter, Duration fraudAlertAfter, Duration fraudTimeoutAfter,
                           Duration expiryGrace, Duration closeAfter, Duration closeGiveUpAfter,
                           Duration unknownAlertAfter, Duration unknownReviewAfter, int batchSize,
                           int lookupBatchSize, String qrEventType, String pushEventType) {

    public JobsSettings {
        requirePositive(orphanAfter, "orphanAfter");
        requirePositive(fraudAlertAfter, "fraudAlertAfter");
        requirePositive(fraudTimeoutAfter, "fraudTimeoutAfter");
        Objects.requireNonNull(expiryGrace, "expiryGrace");
        if (expiryGrace.isNegative()) {
            throw new IllegalArgumentException("expiryGrace no puede ser negativa");
        }
        requirePositive(closeAfter, "closeAfter");
        requirePositive(closeGiveUpAfter, "closeGiveUpAfter");
        requirePositive(unknownAlertAfter, "unknownAlertAfter");
        requirePositive(unknownReviewAfter, "unknownReviewAfter");
        if (batchSize < 1 || lookupBatchSize < 1) {
            throw new IllegalArgumentException("Los lotes deben ser >= 1");
        }
        if (qrEventType == null || qrEventType.isBlank() || pushEventType == null || pushEventType.isBlank()) {
            throw new IllegalArgumentException("Los tipos de evento de la bandeja son obligatorios");
        }
    }

    /** Valores iniciales del plan: gracia 120 s, alerta de {@code RISK_PENDING} a los 5 min (D-7). */
    public static JobsSettings defaults() {
        return new JobsSettings(Duration.ofMinutes(3), Duration.ofMinutes(5), Duration.ofMinutes(15),
                Duration.ofSeconds(120), Duration.ofMinutes(5), Duration.ofHours(24), Duration.ofMinutes(10),
                Duration.ofHours(1), 50, 20, "codi.qr.payment_received", "codi.pn.payment_received");
    }

    /** @return tipo de evento de la bandeja que representa un pago liquidado de ese canal */
    public String eventTypeFor(PeyChargeMode channel) {
        return channel == PeyChargeMode.PUSH ? pushEventType : qrEventType;
    }

    public JobsSettings withOrphanAfter(Duration value) {
        return new JobsSettings(value, fraudAlertAfter, fraudTimeoutAfter, expiryGrace, closeAfter, closeGiveUpAfter,
                unknownAlertAfter, unknownReviewAfter, batchSize, lookupBatchSize, qrEventType, pushEventType);
    }

    public JobsSettings withExpiryGrace(Duration value) {
        return new JobsSettings(orphanAfter, fraudAlertAfter, fraudTimeoutAfter, value, closeAfter, closeGiveUpAfter,
                unknownAlertAfter, unknownReviewAfter, batchSize, lookupBatchSize, qrEventType, pushEventType);
    }

    public JobsSettings withBatchSize(int value) {
        return new JobsSettings(orphanAfter, fraudAlertAfter, fraudTimeoutAfter, expiryGrace, closeAfter,
                closeGiveUpAfter, unknownAlertAfter, unknownReviewAfter, value, lookupBatchSize, qrEventType,
                pushEventType);
    }

    public JobsSettings withLookupBatchSize(int value) {
        return new JobsSettings(orphanAfter, fraudAlertAfter, fraudTimeoutAfter, expiryGrace, closeAfter,
                closeGiveUpAfter, unknownAlertAfter, unknownReviewAfter, batchSize, value, qrEventType, pushEventType);
    }

    private static void requirePositive(Duration value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(name + " debe ser positiva");
        }
    }
}
