package com.jclinical.payments.domain.testsupport;

import com.jclinical.payments.domain.conflict.PaymentObservation;
import com.jclinical.payments.domain.intent.IntentSnapshot;
import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import com.jclinical.payments.domain.ledger.LedgerSource;

import java.time.Instant;
import java.util.UUID;

/** Datos de prueba sin PII: todos los ids son sintéticos. */
public final class Fixtures {

    public static final UUID CLINIC = UUID.fromString("20000000-0000-0000-0000-000000000001");
    public static final UUID INTENT = UUID.fromString("10000000-0000-0000-0000-000000000001");
    public static final UUID REQUEST = UUID.fromString("30000000-0000-0000-0000-000000000001");
    public static final UUID HOLD = UUID.fromString("60000000-0000-0000-0000-000000000001");
    public static final String CHARGE = "chg_1";
    public static final long AMOUNT = 15_000L;
    public static final Instant EXPIRES_AT = Instant.parse("2026-12-14T16:00:00Z");
    public static final Instant NOW = Instant.parse("2026-12-14T16:30:00Z");

    private Fixtures() {
    }

    public static IntentSnapshot intent(PaymentIntentStatus status) {
        return new IntentSnapshot(INTENT, CLINIC, REQUEST, 1, HOLD, status, CHARGE, AMOUNT, "MXN",
                EXPIRES_AT, null, null, null, null);
    }

    public static IntentSnapshot intentWithPrimaryColumns(PaymentIntentStatus status, String transactionId) {
        return intent(status).withPayment(transactionId, AMOUNT, EXPIRES_AT.minusSeconds(60));
    }

    /** Observación válida: monto exacto, MXN, antes de la vigencia. */
    public static PaymentObservation payment(String transactionId) {
        return new PaymentObservation(INTENT, transactionId, CHARGE, AMOUNT, "MXN",
                EXPIRES_AT.minusSeconds(60), LedgerSource.WEBHOOK);
    }

    public static PaymentObservation paymentAt(String transactionId, Instant paidAt) {
        return new PaymentObservation(INTENT, transactionId, CHARGE, AMOUNT, "MXN", paidAt, LedgerSource.WEBHOOK);
    }
}
