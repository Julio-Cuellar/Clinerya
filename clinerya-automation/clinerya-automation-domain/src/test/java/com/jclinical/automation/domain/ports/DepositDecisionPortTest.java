package com.jclinical.automation.domain.ports;

import com.jclinical.automation.domain.ports.out.DepositDecisionPort.DepositDecision;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** La decision de anticipo se expresa en centavos enteros; cero significa sin anticipo. */
class DepositDecisionPortTest {

    @Test
    void noDepositIsZeroCents() {
        assertEquals(0L, DepositDecision.NONE.depositCents());
        assertFalse(DepositDecision.NONE.required());
    }

    @Test
    void aPositiveAmountRequiresDeposit() {
        DepositDecision decision = new DepositDecision(50_000L);

        assertTrue(decision.required());
        assertEquals(50_000L, decision.depositCents());
    }

    @Test
    void aNegativeAmountIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> new DepositDecision(-1L));
    }
}
