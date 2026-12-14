package com.jclinical.automation.domain.service;

import java.util.Locale;

/** Texto de un monto en pesos mexicanos para mensajes al paciente; el monto viaja siempre en centavos enteros. */
public final class MoneyLabel {

    private MoneyLabel() {
    }

    /** {@code 50000} es {@code "$500.00"}. */
    public static String mxn(long cents) {
        return String.format(Locale.US, "$%,d.%02d", cents / 100, Math.abs(cents % 100));
    }
}
