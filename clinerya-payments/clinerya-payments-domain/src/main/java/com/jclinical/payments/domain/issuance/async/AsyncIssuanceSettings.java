package com.jclinical.payments.domain.issuance.async;

import java.time.Duration;
import java.util.Objects;

/**
 * Configuracion de la emision asincrona (valores iniciales de piloto del plan H3; ajustar por medicion).
 *
 * @param maxInFlightGlobal llamadas simultaneas a Pey en total (inicial 4)
 * @param maxInFlightPerClinic llamadas simultaneas por clinica (inicial 1)
 * @param queueCapGlobal trabajos vivos en total (inicial 100)
 * @param queueCapPerClinic trabajos vivos por clinica (inicial 10)
 * @param lease duracion del lease del worker (se renueva con heartbeat mientras hay antifraude/renewHold)
 * @param startMargin margen entre {@code acceptance_deadline} y la cota de pago original
 * @param minDeliveryMargin margen minimo de vigencia restante del QR para entregarlo (inicial 2 min)
 * @param shutdownWait espera maxima al apagar; debe ser menor que el timeout total de Pey
 */
public record AsyncIssuanceSettings(int maxInFlightGlobal, int maxInFlightPerClinic, int queueCapGlobal,
                                    int queueCapPerClinic, Duration lease, Duration startMargin,
                                    Duration minDeliveryMargin, Duration shutdownWait) {

    public AsyncIssuanceSettings {
        Objects.requireNonNull(lease, "lease");
        Objects.requireNonNull(startMargin, "startMargin");
        Objects.requireNonNull(minDeliveryMargin, "minDeliveryMargin");
        Objects.requireNonNull(shutdownWait, "shutdownWait");
        if (maxInFlightGlobal < 1 || maxInFlightPerClinic < 1 || queueCapGlobal < 1 || queueCapPerClinic < 1) {
            throw new IllegalArgumentException("Los cupos deben ser al menos 1");
        }
        if (maxInFlightPerClinic > maxInFlightGlobal || queueCapPerClinic > queueCapGlobal) {
            throw new IllegalArgumentException("Un cupo por clinica no puede exceder el global");
        }
    }

    public static AsyncIssuanceSettings pilotDefaults() {
        return new AsyncIssuanceSettings(4, 1, 100, 10, Duration.ofSeconds(120), Duration.ofMinutes(2),
                Duration.ofMinutes(2), Duration.ofSeconds(50));
    }
}
