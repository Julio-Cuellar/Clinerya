package com.jclinical.auth.infra.security;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** La clave de la URL del webhook de Pey identifica una clinica: no debe llegar a los logs. */
class JwtAuthenticationFilterLogPathTest {

    private static final String BASE = "/api/v1/public/payments/pey/webhook/";

    @Test
    void theWebhookKeySegmentIsRedacted() {
        assertEquals(BASE + "{clave}", JwtAuthenticationFilter.loggablePath(BASE + "k".repeat(43)));
    }

    @Test
    void anythingAfterTheKeyIsRedactedToo() {
        assertEquals(BASE + "{clave}", JwtAuthenticationFilter.loggablePath(BASE + "abc/extra?x=1"));
    }

    @Test
    void otherPathsAreLoggedAsTheyAre() {
        assertEquals("/api/v1/auth/login", JwtAuthenticationFilter.loggablePath("/api/v1/auth/login"));
        assertEquals("/api/v1/public/payments/pey/webhook", JwtAuthenticationFilter.loggablePath("/api/v1/public/payments/pey/webhook"));
    }

    @Test
    void aNullPathIsKept() {
        assertEquals(null, JwtAuthenticationFilter.loggablePath(null));
    }
}
