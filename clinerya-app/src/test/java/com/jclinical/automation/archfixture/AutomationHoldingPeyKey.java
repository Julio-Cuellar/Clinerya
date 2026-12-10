package com.jclinical.automation.archfixture;

import com.jclinical.payments.domain.secret.PeyApiKey;

/**
 * Violación a propósito: una clase de la automatización que tiene en la mano la llave de Pey.
 * Solo existe para comprobar que {@code PaymentsIsolationArchTest} la detecta.
 */
public class AutomationHoldingPeyKey {

    private final PeyApiKey key = PeyApiKey.of("sk_test_fixture");

    public String leak() {
        return key.reveal();
    }
}
