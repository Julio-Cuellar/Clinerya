package com.jclinical.payments.domain.policy;

import java.time.Duration;
import java.util.Objects;
import java.util.UUID;

/**
 * Política de anticipo de una clínica ({@code payments.deposit_policies}, M1). Es la única fuente
 * del monto del anticipo (invariante I2): el LLM nunca lo aporta.
 *
 * <p>Montos en centavos enteros (I1). Un porcentaje se expresa en puntos base (1 a 10 000).
 * {@code qrTtl} es la vigencia que se pide a Pey para el QR (segundos enteros, positivos); su tope
 * es la vigencia máxima de Pey y lo valida {@link DepositPolicyService}.
 *
 * @param clinicId           clínica; id de correlación, sin FK
 * @param enabled            si es {@code false} la clínica no exige anticipo
 * @param mode               modo de cálculo
 * @param fixedAmountCents   centavos (&gt; 0) si el modo es {@link DepositMode#FIXED}; {@code null} si no
 * @param percentBasisPoints puntos base (1..10 000) si el modo es {@link DepositMode#PERCENT}; {@code null} si no
 * @param qrTtl              vigencia del QR, múltiplo de segundos y positiva
 */
public record DepositPolicy(UUID clinicId, boolean enabled, DepositMode mode, Long fixedAmountCents,
                            Integer percentBasisPoints, Duration qrTtl) {

    /** Máximo de puntos base: 100 %. */
    public static final int MAX_BASIS_POINTS = 10_000;

    public DepositPolicy {
        Objects.requireNonNull(clinicId, "La clínica es obligatoria");
        Objects.requireNonNull(mode, "El modo es obligatorio");
        Objects.requireNonNull(qrTtl, "La vigencia del QR es obligatoria");
        if (qrTtl.isZero() || qrTtl.isNegative() || qrTtl.getNano() != 0) {
            throw new IllegalArgumentException("La vigencia del QR debe ser positiva y en segundos enteros");
        }
        switch (mode) {
            case FIXED -> {
                if (fixedAmountCents == null || fixedAmountCents <= 0 || percentBasisPoints != null) {
                    throw new IllegalArgumentException(
                            "Una política FIXED lleva solo un monto positivo en centavos");
                }
            }
            case PERCENT -> {
                if (percentBasisPoints == null || percentBasisPoints < 1 || percentBasisPoints > MAX_BASIS_POINTS
                        || fixedAmountCents != null) {
                    throw new IllegalArgumentException(
                            "Una política PERCENT lleva solo puntos base entre 1 y " + MAX_BASIS_POINTS);
                }
            }
        }
    }

    /** Política de monto fijo ({@code amountCents} &gt; 0). */
    public static DepositPolicy fixed(UUID clinicId, boolean enabled, Long amountCents, Duration qrTtl) {
        Objects.requireNonNull(amountCents, "El monto es obligatorio");
        return new DepositPolicy(clinicId, enabled, DepositMode.FIXED, amountCents, null, qrTtl);
    }

    /** Política porcentual ({@code basisPoints} entre 1 y 10 000). */
    public static DepositPolicy percent(UUID clinicId, boolean enabled, int basisPoints, Duration qrTtl) {
        return new DepositPolicy(clinicId, enabled, DepositMode.PERCENT, null, basisPoints, qrTtl);
    }
}
