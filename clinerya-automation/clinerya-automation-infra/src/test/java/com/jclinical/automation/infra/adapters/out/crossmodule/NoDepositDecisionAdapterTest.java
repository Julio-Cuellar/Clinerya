package com.jclinical.automation.infra.adapters.out.crossmodule;

import com.jclinical.automation.domain.model.AppointmentRequest;
import com.jclinical.automation.domain.ports.out.DepositDecisionPort.DepositDecision;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** Hasta que B2/A3 entregue la politica real, el adaptador por defecto no exige anticipo (comportamiento actual). */
class NoDepositDecisionAdapterTest {

    @Test
    void neverRequiresADeposit() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 12, 9, 0);
        AppointmentRequest request = new AppointmentRequest(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), "Ana", "5215512345678", UUID.randomUUID(), "Dra. B", now.plusDays(1),
                now.plusDays(1).plusMinutes(30), UUID.randomUUID(), AppointmentRequest.Status.PENDING, List.of(), null, null,
                now, null);

        DepositDecision decision = new NoDepositDecisionAdapter().decide(request);

        assertEquals(DepositDecision.NONE, decision);
        assertFalse(decision.required());
    }
}
