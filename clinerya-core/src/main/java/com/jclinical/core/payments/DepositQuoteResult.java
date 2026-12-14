package com.jclinical.core.payments;

import java.util.Objects;

/**
 * Resultado público de {@link DepositQuotePort#quote}: lo único que otros módulos conocen de la política de anticipo
 * de una clínica. Es un contrato mínimo a propósito: no expone la política, la cuenta de Pey ni la vigencia del QR.
 * <p>
 * Unidades: {@code amountCents} son centavos enteros de MXN (I1). El monto solo existe con
 * {@link Outcome#REQUIRED}; en cualquier otro resultado vale 0, de modo que ningún consumidor puede mostrar o
 * cobrar un monto que la política no haya fijado.
 *
 * @param outcome     qué decidió la política
 * @param amountCents anticipo en centavos; positivo solo con {@code REQUIRED}
 */
public record DepositQuoteResult(Outcome outcome, long amountCents) {

    /** Decisión de la cotización. */
    public enum Outcome {
        /** La clínica no exige anticipo para este servicio. */
        NOT_REQUIRED,
        /** Se exige el anticipo de {@code amountCents}, dentro del límite de cobro vigente. */
        REQUIRED,
        /** La política exigiría un anticipo que supera el límite de cobro vigente: no se cobra ni se inventa un monto. */
        EXCEEDS_LIMIT,
        /** La política exige anticipo pero la clínica no puede cobrarlo (sin cuenta activa o configuración inválida). */
        NOT_CONFIGURED
    }

    public DepositQuoteResult {
        Objects.requireNonNull(outcome, "El resultado es obligatorio");
        if (outcome == Outcome.REQUIRED) {
            if (amountCents <= 0) {
                throw new IllegalArgumentException("Un anticipo exigido lleva un monto positivo");
            }
        } else if (amountCents != 0) {
            throw new IllegalArgumentException("Sin anticipo exigible no hay monto");
        }
    }

    public static DepositQuoteResult notRequired() {
        return new DepositQuoteResult(Outcome.NOT_REQUIRED, 0L);
    }

    public static DepositQuoteResult required(long amountCents) {
        return new DepositQuoteResult(Outcome.REQUIRED, amountCents);
    }

    public static DepositQuoteResult exceedsLimit() {
        return new DepositQuoteResult(Outcome.EXCEEDS_LIMIT, 0L);
    }

    public static DepositQuoteResult notConfigured() {
        return new DepositQuoteResult(Outcome.NOT_CONFIGURED, 0L);
    }

    /** {@code true} solo si hay un anticipo que cobrar. */
    public boolean requiresDeposit() {
        return outcome == Outcome.REQUIRED;
    }

    /** {@code true} cuando la política exigiría anticipo pero no se puede cobrar: requiere que alguien lo revise. */
    public boolean needsReview() {
        return outcome == Outcome.EXCEEDS_LIMIT || outcome == Outcome.NOT_CONFIGURED;
    }
}
