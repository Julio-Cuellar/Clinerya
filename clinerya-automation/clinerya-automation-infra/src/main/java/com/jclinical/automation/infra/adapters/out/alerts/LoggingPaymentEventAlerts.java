package com.jclinical.automation.infra.adapters.out.alerts;

import com.jclinical.automation.domain.ports.out.PaymentEventAlertsPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.UUID;

/**
 * Alertas de pago como lineas de log estructuradas ({@code ALERT name=... key=value}) a nivel ERROR, en un logger
 * dedicado para que el monitoreo las filtre. Solo ids: nunca telefono, nombre ni payload (I9).
 */
public class LoggingPaymentEventAlerts implements PaymentEventAlertsPort {

    public static final String LOGGER_NAME = "com.jclinical.automation.alerts";

    private static final Logger ALERT_LOG = LoggerFactory.getLogger(LOGGER_NAME);

    @Override
    public void lateIssuedOnTerminalRequest(UUID clinicId, UUID requestId, UUID intentId, int attemptNumber) {
        ALERT_LOG.error("ALERT name=LATE_ISSUED_ON_TERMINAL_REQUEST clinicId={} requestId={} intentId={} attempt={}",
                clinicId, requestId, intentId, attemptNumber);
    }

    @Override
    public void qrNotDelivered(UUID clinicId, UUID requestId, UUID intentId, int attemptNumber, QrFailure reason) {
        ALERT_LOG.error("ALERT name=PAYMENT_QR_NOT_DELIVERED clinicId={} requestId={} intentId={} attempt={} reason={}",
                clinicId, requestId, intentId, attemptNumber, reason);
    }

    @Override
    public void paymentMessageNotDelivered(UUID clinicId, UUID intentId, int attemptNumber, String reason) {
        ALERT_LOG.error("ALERT name=PAYMENT_MESSAGE_NOT_DELIVERED clinicId={} intentId={} attempt={} reason={}",
                clinicId, intentId, attemptNumber, reason);
    }
}
