package com.jclinical.payments.domain.fraud;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** Puerto síncrono PRE_QR. Los importes se expresan en centavos MXN y la decisión bloquea la emisión salvo ALLOW. */
public interface FraudAssessmentPort {
    /** Evalúa PRE_QR de forma síncrona; debe responder en un máximo total de 800 ms y fallar cerrado. */
    PreQrResponse assessPreQr(PreQrRequest request);

    enum Channel { PUSH, QR }
    enum Decision { ALLOW, REVIEW, BLOCK }
    enum PreQrReason { AMOUNT_MISMATCH_PRE_QR, MAX_REISSUES_EXCEEDED, EXCESSIVE_UNPAID_INTENTS_24H, EXCESSIVE_EXPIRED_HOLDS_7D, CLINIC_VELOCITY_SPIKE, AMOUNT_OUTLIER_HIGH, NEW_PATIENT_HIGH_AMOUNT }
    enum PostReason { POST_AMOUNT_MISMATCH, DUPLICATE_PAYMENT_WEBHOOK, LATE_PAYMENT_AFTER_EXPIRY, HOLD_EXPIRED_AT_PAYMENT, HIGH_PATIENT_PAYMENT_FREQ_24H }
    enum IntentStatus { ISSUED, RISK_PENDING, PAID, EXPIRED, CANCELLED }

    /** PRE_QR request conforme al contrato antifraud v1.0; campos temporales conservan su offset ISO-8601. */
    record PreQrRequest(String schemaVersion, UUID requestId, String stage, UUID clinicId, UUID paymentIntentId,
                        Channel channel, long amountCents, long expectedAmountCents, String currency,
                        int attemptNumber, int maxReissues, String patientHmac, PreQrSignals signals,
                        OffsetDateTime requestedAt) {
        public PreQrRequest { require(schemaVersion, "1.0"); require(stage, "PRE_QR"); require(currency, "MXN"); }
    }
    record PreQrSignals(int patientUnpaidIntents24h, int patientExpiredHolds7d, int patientPaidIntents30d,
                        int clinicActiveIntents10m, long clinicAvgDepositCents, boolean isNewPatient) { }
    /** PRE_QR response; todo campo es obligatorio y decision ALLOW es el único resultado habilitante. */
    record PreQrResponse(String schemaVersion, UUID assessmentId, UUID requestId, UUID paymentIntentId,
                         String stage, Decision decision, int score, String policyVersion,
                         List<PreQrReason> reasonCodes, OffsetDateTime evaluatedAt) {
        public PreQrResponse { require(schemaVersion,"1.0"); require(stage,"PRE_QR"); require(policyVersion,"v1.0.0"); reasonCodes=List.copyOf(reasonCodes); }
    }
    record FraudAssessmentRequested(String schemaVersion, UUID eventId, OffsetDateTime occurredAt, String stage,
            UUID clinicId, UUID paymentIntentId, String peyTransactionId, String webhookId, Channel channel,
            long expectedAmountCents, long paidAmountCents, String currency, IntentStatus intentStatusAtWebhook,
            OffsetDateTime intentExpiresAt, OffsetDateTime paidAt, boolean holdStillValid, String patientHmac,
            PostSignals signals) {
        public FraudAssessmentRequested { require(schemaVersion,"1.0"); require(stage,"POST_WEBHOOK"); require(currency,"MXN"); }
    }
    record PostSignals(int previousWebhooksForIntent, int patientPaidIntents24h, long clinicAvgDepositCents) { }
    record FraudAssessmentCompleted(String schemaVersion, UUID eventId, UUID correlationEventId, UUID paymentIntentId,
            UUID clinicId, String stage, Decision decision, int score, String policyVersion,
            List<PostReason> reasonCodes, OffsetDateTime evaluatedAt) {
        public FraudAssessmentCompleted { require(schemaVersion,"1.0"); require(stage,"POST_WEBHOOK"); require(policyVersion,"v1.0.0"); reasonCodes=List.copyOf(reasonCodes); }
    }
    private static void require(String actual, String expected) { if (!expected.equals(actual)) throw new IllegalArgumentException("Invalid antifraud contract value"); }
}
