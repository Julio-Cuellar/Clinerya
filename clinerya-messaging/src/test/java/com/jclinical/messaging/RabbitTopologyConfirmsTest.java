package com.jclinical.messaging;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.jclinical.messaging.config.RabbitTopologyConfig;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory.ConfirmType;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * B15: la plantilla compartida publica con confirms correlacionados y {@code mandatory}, de modo que un
 * mensaje sin ruta se devuelve (y el relay lo trata como fallo) en vez de perderse en silencio. El
 * callback de returns nunca escribe el cuerpo del mensaje devuelto.
 */
class RabbitTopologyConfirmsTest {

    private final RabbitTopologyConfig config = new RabbitTopologyConfig();

    @Test
    void enablesCorrelatedConfirmsAndReturnsOnTheCachingConnectionFactory() {
        CachingConnectionFactory connectionFactory = new CachingConnectionFactory("localhost");

        config.rabbitTemplate(connectionFactory, new Jackson2JsonMessageConverter());

        assertTrue(connectionFactory.isPublisherConfirms(), "confirms correlacionados");
        assertFalse(connectionFactory.isSimplePublisherConfirms(), "correlacionados, no simples");
        assertTrue(connectionFactory.isPublisherReturns());
        assertEquals(ConfirmType.CORRELATED, ReflectionTestUtils.getField(connectionFactory, "confirmType"));
    }

    @Test
    void templateIsMandatoryAndHasAReturnsCallback() {
        RabbitTemplate template = config.rabbitTemplate(new CachingConnectionFactory("localhost"),
                new Jackson2JsonMessageConverter());

        assertNotNull(ReflectionTestUtils.getField(template, "mandatoryExpression"));
        assertEquals(Boolean.TRUE, ReflectionTestUtils.invokeMethod(template, "isMandatoryFor", new Message(new byte[0])));
        assertNotNull(ReflectionTestUtils.getField(template, "returnsCallback"));
    }

    @Test
    void returnsCallbackLogsExchangeAndRoutingKeyButNeverTheBody() {
        RabbitTemplate template = config.rabbitTemplate(new CachingConnectionFactory("localhost"),
                new Jackson2JsonMessageConverter());
        RabbitTemplate.ReturnsCallback callback =
                (RabbitTemplate.ReturnsCallback) ReflectionTestUtils.getField(template, "returnsCallback");
        Logger logger = (Logger) LoggerFactory.getLogger(RabbitTopologyConfig.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        Level previous = logger.getLevel();
        logger.setLevel(Level.TRACE);
        try {
            callback.returnedMessage(new ReturnedMessage(
                    new Message("paciente con diabetes".getBytes(StandardCharsets.UTF_8)),
                    312, "NO_ROUTE", "jclinical.domain.events", "appointment.confirmed"));
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(previous);
        }

        String logged = appender.list.stream().map(ILoggingEvent::getFormattedMessage)
                .reduce("", (a, b) -> a + b + "\n");
        assertTrue(logged.contains("appointment.confirmed"), logged);
        assertTrue(logged.contains("NO_ROUTE"), logged);
        assertFalse(logged.contains("diabetes"), logged);
    }
}
