package com.jclinical.users.infra.adapters.in.web;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * El bus de depuracion registra cada evento de aplicacion de {@code com.jclinical}. Un evento puede llevar datos
 * personales (p. ej. {@code RealtimePush} con el telefono de WhatsApp del paciente): el registro solo puede nombrar
 * la clase del evento, jamas su {@code toString()}.
 */
class DebugEventListenerTest {

    /** Evento de prueba cuyo {@code toString()} (el de un record) expone un dato personal, igual que {@code ChatActivity}. */
    private record ChatActivityLike(String phone) {
    }

    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final Logger logger = (Logger) LoggerFactory.getLogger(DebugEventListener.class);

    @BeforeEach
    void attach() {
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void detach() {
        logger.detachAppender(appender);
    }

    @Test
    void theEventClassIsLoggedButNeverTheEventContents() {
        new DebugEventListener().handleAnyEvent(new ChatActivityLike("525599990001"));

        assertEquals(1, appender.list.size());
        String line = appender.list.get(0).getFormattedMessage();
        assertTrue(line.contains("ChatActivityLike"), "nombra la clase del evento: " + line);
        assertFalse(line.contains("525599990001"), "no registra el telefono: " + line);
    }

    @Test
    void eventsOutsideTheApplicationPackagesAreIgnored() {
        new DebugEventListener().handleAnyEvent("un evento de Spring");

        assertEquals(0, appender.list.size());
    }
}
