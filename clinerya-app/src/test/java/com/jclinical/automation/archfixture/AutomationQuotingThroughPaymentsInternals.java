package com.jclinical.automation.archfixture;

import com.jclinical.payments.domain.policy.DepositPolicyService;

import java.util.UUID;

/**
 * Violación a propósito: una clase de la automatización que cotiza el anticipo llamando a la clase interna de
 * Payments en vez del contrato público de core. Solo existe para comprobar que {@code PaymentsIsolationArchTest} la
 * detecta.
 */
public class AutomationQuotingThroughPaymentsInternals {

    private final DepositPolicyService policy;

    public AutomationQuotingThroughPaymentsInternals(DepositPolicyService policy) {
        this.policy = policy;
    }

    public long quote(UUID clinicId, long totalCents) {
        return policy.quoteDeposit(clinicId, totalCents).amountCents();
    }
}
