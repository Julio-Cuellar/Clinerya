package com.jclinical.auth.infra.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.InsufficientAuthenticationException;

class UnauthorizedEntryPointTest {

    private final UnauthorizedEntryPoint entryPoint = new UnauthorizedEntryPoint();

    @Test
    void answers401SoTheClientCanRenewTheSessionWithItsRefreshCookie() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();

        entryPoint.commence(new MockHttpServletRequest("GET", "/api/v1/auth/me"), response,
                new InsufficientAuthenticationException("expired"));

        assertEquals(401, response.getStatus());
    }

    @Test
    void explainsInJsonWithoutLeakingWhyTheTokenWasRejected() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();

        entryPoint.commence(new MockHttpServletRequest("GET", "/api/v1/auth/me"), response,
                new InsufficientAuthenticationException("JWT expired at 2026-12-07T11:28:00Z"));

        assertTrue(response.getContentType().startsWith("application/json"));
        String body = response.getContentAsString();
        assertTrue(body.contains("\"code\":\"UNAUTHENTICATED\""));
        assertTrue(body.contains("\"message\""));
        assertTrue(!body.contains("JWT expired"), "the internal reason must not reach the client");
    }
}
