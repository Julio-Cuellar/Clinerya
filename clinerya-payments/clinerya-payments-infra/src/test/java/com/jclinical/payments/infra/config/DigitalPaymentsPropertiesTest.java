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
        assertEquals(3, properties.getResendMaxPerHour());
        assertEquals(2, properties.getResendMinimumIntervalMinutes());
        properties.setResendMaxPerHour(4);
        properties.setResendMinimumIntervalMinutes(5);
        assertEquals(4, properties.getResendMaxPerHour());
        assertEquals(5, properties.getResendMinimumIntervalMinutes());
    }
}
