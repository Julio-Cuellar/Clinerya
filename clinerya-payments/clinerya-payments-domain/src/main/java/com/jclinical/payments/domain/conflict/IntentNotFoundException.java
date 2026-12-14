package com.jclinical.payments.domain.conflict;

import java.util.UUID;

/** El intent referido no existe en Payments. */
public class IntentNotFoundException extends IllegalArgumentException {

    public IntentNotFoundException(UUID intentId) {
        super("No existe el intent " + intentId);
    }
}
