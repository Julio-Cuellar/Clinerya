package com.jclinical.payments.infra.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DigitalPaymentsPropertiesTest {
    @Test
    void digitalPaymentsAreEnabledByDefaultAndCanBeDisabled() {
        DigitalPaymentsProperties properties = new DigitalPaymentsProperties();
        assertTrue(properties.isEnabled());
        properties.setEnabled(false);
        assertFalse(properties.isEnabled());
    }
}
