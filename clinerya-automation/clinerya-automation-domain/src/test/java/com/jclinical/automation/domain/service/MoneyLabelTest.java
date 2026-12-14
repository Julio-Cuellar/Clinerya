package com.jclinical.automation.domain.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** El monto viaja y se guarda en centavos (I1); solo se formatea al escribirle al paciente. */
class MoneyLabelTest {

    @Test
    void centsAreRenderedAsPesosOnlyAtTheMessage() {
        assertEquals("$0.05", MoneyLabel.mxn(5));
        assertEquals("$1.00", MoneyLabel.mxn(100));
        assertEquals("$500.00", MoneyLabel.mxn(50_000));
        assertEquals("$1,234,567.89", MoneyLabel.mxn(123_456_789));
    }
}
