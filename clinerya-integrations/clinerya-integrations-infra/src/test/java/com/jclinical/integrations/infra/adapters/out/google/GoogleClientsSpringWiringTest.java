package com.jclinical.integrations.infra.adapters.out.google;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Constructor;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Con dos constructores Spring solo usa el marcado con @Autowired; sin la marca intenta un
 * constructor vacio inexistente y la aplicacion no arranca.
 */
class GoogleClientsSpringWiringTest {

    private static boolean hasAutowiredConstructor(Class<?> type) {
        return Arrays.stream(type.getDeclaredConstructors())
                .map(Constructor::getAnnotations)
                .anyMatch(annotations -> Arrays.stream(annotations).anyMatch(Autowired.class::isInstance));
    }

    @Test
    void oauthClientDeclaresTheConstructorSpringMustUse() {
        assertTrue(hasAutowiredConstructor(GoogleOAuthClient.class));
    }

    @Test
    void calendarEventClientDeclaresTheConstructorSpringMustUse() {
        assertTrue(hasAutowiredConstructor(GoogleCalendarEventClient.class));
    }
}
