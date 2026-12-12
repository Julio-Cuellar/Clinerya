package com.jclinical.payments.domain.issuance;

import com.jclinical.payments.domain.pey.PeyChargeMode;
import com.jclinical.payments.domain.policy.DepositLimits;

import java.time.Duration;
import java.util.Objects;

/**
 * Configuracion de la emision.
 *
 * @param channel canal por defecto: QR (decision de diseno); PUSH solo por configuracion explicita
 * @param maxReissues reemisiones maximas que informa el contrato PRE_QR
 * @param holdMargin margen del hold sobre la vigencia del QR (D-2; propuesta 10 min); no es {@code M_barrido}
 * @param limits limite de cobro CoDi (centavos) y vigencia maxima del QR en Pey
 * @param concept concepto visible para el pagador: no vacio, maximo 40 caracteres y sin datos personales
 */
public record IssuanceSettings(PeyChargeMode channel, int maxReissues, Duration holdMargin, DepositLimits limits,
                               String concept) {

    /** Vigencia minima que acepta Pey para un QR o un push, en segundos. */
    public static final int MIN_QR_TTL_SECONDS = 360;

    public IssuanceSettings {
        Objects.requireNonNull(channel, "channel");
        Objects.requireNonNull(holdMargin, "holdMargin");
        Objects.requireNonNull(limits, "limits");
        if (maxReissues < 0) {
            throw new IllegalArgumentException("maxReissues no puede ser negativo");
        }
        if (holdMargin.isNegative()) {
            throw new IllegalArgumentException("El margen del hold no puede ser negativo");
        }
        if (concept == null || concept.isBlank() || concept.length() > 40) {
            throw new IllegalArgumentException("El concepto es obligatorio y admite hasta 40 caracteres");
        }
    }
}
