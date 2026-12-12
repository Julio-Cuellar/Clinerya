package com.jclinical.automation.infra.adapters.out.crossmodule;

import com.jclinical.automation.domain.model.AppointmentRequest;
import com.jclinical.automation.domain.ports.out.DepositDecisionPort;

/**
 * Adaptador de respaldo de la decision de anticipo: nunca lo exige. Lo elige {@code AutomationDepositConfig} solo
 * cuando Payments no publica el contrato de cotizacion (limites externos sin configurar: fail-closed); con el
 * contrato presente lo sustituye {@link QuotedDepositDecisionAdapter} (A3).
 */
public class NoDepositDecisionAdapter implements DepositDecisionPort {

    @Override
    public DepositDecision decide(AppointmentRequest request) {
        return DepositDecision.NONE;
    }
}
