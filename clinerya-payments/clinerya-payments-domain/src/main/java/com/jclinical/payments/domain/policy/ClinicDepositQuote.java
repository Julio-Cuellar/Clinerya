package com.jclinical.payments.domain.policy;

import com.jclinical.core.payments.DepositQuotePort;
import com.jclinical.core.payments.DepositQuoteResult;
import com.jclinical.payments.domain.account.PeyAccountNotConfiguredException;

import java.util.Objects;
import java.util.UUID;

/**
 * Implementación en Payments del contrato público {@link DepositQuotePort}: traduce {@link DepositPolicyService#quoteDeposit}
 * al resultado mínimo de core sin exponer la política, la cuenta ni la vigencia del QR. Sin Spring ni estado.
 */
public class ClinicDepositQuote implements DepositQuotePort {

    private final DepositPolicyService policy;

    public ClinicDepositQuote(DepositPolicyService policy) {
        this.policy = Objects.requireNonNull(policy, "policy");
    }

    /**
     * Centavos enteros (I1), solo lectura. Sin cuenta de Pey activa o con una vigencia de QR fuera del máximo de Pey
     * el resultado es {@code NOT_CONFIGURED}; sobre el límite CoDi, {@code EXCEEDS_LIMIT}. Cualquier otro fallo se
     * propaga.
     */
    @Override
    public DepositQuoteResult quote(UUID clinicId, long serviceTotalCents) {
        DepositQuote quote;
        try {
            quote = policy.quoteDeposit(clinicId, serviceTotalCents);
        } catch (PeyAccountNotConfiguredException | QrTtlOutOfRangeException notConfigured) {
            return DepositQuoteResult.notConfigured();
        }
        return switch (quote.decision()) {
            case NOT_REQUIRED -> DepositQuoteResult.notRequired();
            case REQUIRED -> DepositQuoteResult.required(quote.amountCents());
            case EXCEEDS_CODI_LIMIT -> DepositQuoteResult.exceedsLimit();
        };
    }
}
