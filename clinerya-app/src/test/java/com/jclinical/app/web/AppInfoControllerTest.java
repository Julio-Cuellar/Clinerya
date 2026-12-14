package com.jclinical.app.web;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AppInfoControllerTest {

    @Test
    void exposesServiceIdentityAndHealth() {
        AppInfoController.AppInfoResponse response = new AppInfoController().getInfo();
        assertEquals("Clinerya API", response.name());
        assertEquals("0.10.0-beta.1", response.version());
        assertEquals("beta", response.environment());
        assertEquals("UP", response.status());
    }
}
