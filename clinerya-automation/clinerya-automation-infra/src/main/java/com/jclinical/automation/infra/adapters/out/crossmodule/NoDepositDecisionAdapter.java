package com.jclinical.automation.infra.adapters.out.crossmodule;

import com.jclinical.automation.domain.model.AppointmentRequest;
import com.jclinical.automation.domain.ports.out.DepositDecisionPort;

/**
 * Adaptador por defecto de la decision de anticipo: nunca lo exige. Es el comportamiento actual de Automation
 * y se mantiene hasta que B2/A3 entregue la politica real de Payments; ese adaptador sustituye a este bean.
 */
public class NoDepositDecisionAdapter implements DepositDecisionPort {

    @Override
    public DepositDecision decide(AppointmentRequest request) {
        return DepositDecision.NONE;
    }
}
