package com.jclinical.payments.infra.events;

import com.jclinical.payments.domain.fraud.FraudAssessmentPort.FraudAssessmentRequested;

import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;

/**
 * {@code fraud.assessment.requested} tal como viaja al servicio antifraude (contrato v1.0, JSON de camelCase).
 *
 * <p>Existe porque el convertidor compartido del {@code RabbitTemplate} escribe los instantes como números
 * (epoch en segundos) y el contrato exige {@code date-time} ISO-8601 con zona: aquí los instantes ya son texto
 * ({@link DateTimeFormatter#ISO_OFFSET_DATE_TIME}, que siempre incluye los segundos). Es un record de datos
 * simple: el relay del outbox lo reconstruye por nombre de clase. Montos en centavos enteros; sin datos personales
 * ({@code patientHmac} es un seudónimo).
 */
public record FraudAssessmentRequestedMessage(
        String schemaVersion,
        String eventId,
        String occurredAt,
        String stage,
        String clinicId,
        String paymentIntentId,
        String peyTransactionId,
        String webhookId,
        String channel,
        long expectedAmountCents,
        long paidAmountCents,
        String currency,
        String intentStatusAtWebhook,
        String intentExpiresAt,
        String paidAt,
        boolean holdStillValid,
        String patientHmac,
        Signals signals) {

    /** Señales POST_WEBHOOK del contrato. */
    public record Signals(int previousWebhooksForIntent, int patientPaidIntents24h, long clinicAvgDepositCents) {
    }

    /** Traduce el record del dominio al cuerpo del contrato. */
    public static FraudAssessmentRequestedMessage from(FraudAssessmentRequested event) {
        return new FraudAssessmentRequestedMessage(event.schemaVersion(), event.eventId().toString(),
                iso(event.occurredAt()), event.stage(), event.clinicId().toString(),
                event.paymentIntentId().toString(), event.peyTransactionId(), event.webhookId(),
                event.channel().name(), event.expectedAmountCents(), event.paidAmountCents(), event.currency(),
                event.intentStatusAtWebhook().name(), iso(event.intentExpiresAt()), iso(event.paidAt()),
                event.holdStillValid(), event.patientHmac(), new Signals(event.signals().previousWebhooksForIntent(),
                        event.signals().patientPaidIntents24h(), event.signals().clinicAvgDepositCents()));
    }

    private static String iso(OffsetDateTime value) {
        return DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(value);
    }
}
