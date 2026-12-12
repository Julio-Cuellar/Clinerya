package com.jclinical.payments.infra.config;

import com.jclinical.payments.domain.agenda.HoldStatus;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class PaymentCasesConfigTest {

    @Test
    void parsesTheSettledEventTypesIgnoringBlanksAndSpaces() {
        assertEquals(Set.of("payment.completed", "payment.settled"),
                PaymentCasesConfig.parseTypes(" payment.completed , ,payment.settled,"));
    }

    @Test
    void withoutAnAgendaAdapterTheHoldIsUnknownNeverLost() {
        var port = new PaymentCasesConfig().unknownHoldReadPort();

        var view = port.find(UUID.randomUUID());

        assertEquals(HoldStatus.UNKNOWN, view.status());
        assertFalse(view.isLostAt(java.time.Instant.now()));
    }
}
