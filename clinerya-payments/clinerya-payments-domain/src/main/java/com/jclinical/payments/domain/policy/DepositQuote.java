package com.jclinical.payments.domain.policy;

import java.time.Duration;
import java.util.Objects;

/**
 * Resultado de {@link DepositPolicyService#quoteDeposit}. Es la única fuente del monto del anticipo;
 * el LLM no lo calcula, propone ni modifica (I2) y la conversación solo recibe la decisión.
 *
 * @param decision    si se exige anticipo
 * @param amountCents centavos enteros (I1): el anticipo calculado; 0 si {@link Decision#NOT_REQUIRED}
 * @param qrTtl       vigencia del QR de la política; {@code null} si {@link Decision#NOT_REQUIRED}
 */
public record DepositQuote(Decision decision, long amountCents, Duration qrTtl) {

    /** Decisión de la cotización. */
    public enum Decision {
        /** La clínica no exige anticipo (sin política, política desactivada o anticipo de 0 centavos). */
        NOT_REQUIRED,
        /** Se exige el anticipo de {@code amountCents}, dentro del límite CoDi. */
        REQUIRED,
        /** Se exigiría, pero {@code amountCents} supera el límite CoDi vigente: no se emite cobro. */
        EXCEEDS_CODI_LIMIT
    }

    public DepositQuote {
        Objects.requireNonNull(decision, "La decisión es obligatoria");
        if (decision == Decision.NOT_REQUIRED) {
            if (amountCents != 0 || qrTtl != null) {
                throw new IllegalArgumentException("Sin anticipo no hay monto ni vigencia");
            }
        } else if (amountCents <= 0 || qrTtl == null) {
            throw new IllegalArgumentException("Un anticipo exigido lleva monto positivo y vigencia");
        }
    }

    public static DepositQuote notRequired() {
        return new DepositQuote(Decision.NOT_REQUIRED, 0L, null);
    }

    public static DepositQuote required(long amountCents, Duration qrTtl) {
        return new DepositQuote(Decision.REQUIRED, amountCents, qrTtl);
    }

    public static DepositQuote exceedsCodiLimit(long amountCents, Duration qrTtl) {
        return new DepositQuote(Decision.EXCEEDS_CODI_LIMIT, amountCents, qrTtl);
    }
}
