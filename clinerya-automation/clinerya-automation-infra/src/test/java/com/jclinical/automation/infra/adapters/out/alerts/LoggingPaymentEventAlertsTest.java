package com.jclinical.automation.infra.adapters.out.alerts;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** N-26: la alerta {@code LATE_ISSUED_ON_TERMINAL_REQUEST} es una linea ERROR estructurada, solo con ids (I9). */
class LoggingPaymentEventAlertsTest {

    private final Logger logger = (Logger) LoggerFactory.getLogger(LoggingPaymentEventAlerts.LOGGER_NAME);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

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
    void theAlertLineCarriesOnlyIdsAndTheAlertName() {
        UUID clinic = UUID.randomUUID();
        UUID request = UUID.randomUUID();
        UUID intent = UUID.randomUUID();

        new LoggingPaymentEventAlerts().lateIssuedOnTerminalRequest(clinic, request, intent, 2);

        assertEquals(1, appender.list.size());
        ILoggingEvent line = appender.list.get(0);
        assertEquals(Level.ERROR, line.getLevel());
        String message = line.getFormattedMessage();
        assertTrue(message.startsWith("ALERT name=LATE_ISSUED_ON_TERMINAL_REQUEST"), message);
        assertTrue(message.contains("requestId=" + request) && message.contains("intentId=" + intent)
                && message.contains("clinicId=" + clinic) && message.contains("attempt=2"), message);
    }

    @Test
    void theQrNotDeliveredAlertCarriesIdsAndTheReasonButNeverPatientDataOrTheQr() {
        UUID clinic = UUID.randomUUID();
        UUID request = UUID.randomUUID();
        UUID intent = UUID.randomUUID();

        new LoggingPaymentEventAlerts().qrNotDelivered(clinic, request, intent, 3,
                com.jclinical.automation.domain.ports.out.PaymentEventAlertsPort.QrFailure.NOT_FOUND);

        assertEquals(1, appender.list.size());
        ILoggingEvent line = appender.list.get(0);
        assertEquals(Level.ERROR, line.getLevel());
        String message = line.getFormattedMessage();
        assertTrue(message.startsWith("ALERT name=PAYMENT_QR_NOT_DELIVERED"), message);
        assertTrue(message.contains("requestId=" + request) && message.contains("intentId=" + intent)
                && message.contains("clinicId=" + clinic) && message.contains("attempt=3")
                && message.contains("reason=NOT_FOUND"), message);
    }
}
