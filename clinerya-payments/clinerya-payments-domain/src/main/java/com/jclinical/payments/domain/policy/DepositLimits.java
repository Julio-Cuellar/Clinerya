package com.jclinical.payments.domain.policy;

import java.time.Duration;
import java.util.Objects;

/**
 * Límites externos configurables (no viven en la base): el límite vigente de un cobro CoDi (Q-L3,
 * §10: se identificó la Circular 2/2025 con 6 000 UDIs, vigencia no verificada, por eso es
 * configurable) y la vigencia máxima que admite Pey para un QR (Q-L4).
 *
 * @param maxChargeCents tope de un cobro, en centavos (&gt; 0)
 * @param maxQrTtl       vigencia máxima del QR en Pey (positiva)
 */
public record DepositLimits(long maxChargeCents, Duration maxQrTtl) {

    public DepositLimits {
        Objects.requireNonNull(maxQrTtl, "La vigencia máxima del QR es obligatoria");
        if (maxChargeCents <= 0) {
            throw new IllegalArgumentException("El límite de cobro debe ser positivo (centavos)");
        }
        if (maxQrTtl.isZero() || maxQrTtl.isNegative()) {
            throw new IllegalArgumentException("La vigencia máxima del QR debe ser positiva");
        }
    }
}
