package com.jclinical.payments.infra.adapters.out.persistence;

import com.jclinical.payments.domain.intent.IntentSnapshot;
import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import com.jclinical.payments.domain.ledger.LedgerAppendResult;
import com.jclinical.payments.domain.ledger.LedgerImmutableFieldMismatchException;
import com.jclinical.payments.domain.ledger.LedgerSource;
import com.jclinical.payments.domain.ledger.PaymentTransaction;
import com.jclinical.payments.domain.ledger.TransactionClass;
import com.jclinical.payments.domain.review.CaseLogEntry;
import com.jclinical.payments.domain.review.ReviewCase;
import com.jclinical.payments.domain.review.ReviewCaseType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Prueba contra PostgreSQL real con M2, M-unknown y M-casos aplicadas. Opcional: solo corre con
 * {@code PAYMENTS_IT_JDBC_URL} (y {@code PAYMENTS_IT_JDBC_USER}/{@code PAYMENTS_IT_JDBC_PASSWORD}).
 * Usar una base desechable: borra ledger, casos, reembolsos e intents. NO se ha ejecutado en el
 * entorno donde se escribió (sin PostgreSQL); surefire tampoco ejecuta los {@code *IT} por defecto.
 */
@EnabledIfEnvironmentVariable(named = "PAYMENTS_IT_JDBC_URL", matches = ".+")
class PaymentCasesIT {

    private static final UUID CLINIC = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final UUID INTENT = UUID.fromString("10000000-0000-0000-0000-0000000000a1");
    private static final Instant PAID_AT = Instant.parse("2026-12-14T15:00:00Z");

    private JdbcTemplate jdbc;
    private JdbcPaymentLedger ledger;
    private JdbcReviewCases cases;
    private JdbcPaymentIntents intents;

    @BeforeEach
    void setUp() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(System.getenv("PAYMENTS_IT_JDBC_URL"),
                System.getenv().getOrDefault("PAYMENTS_IT_JDBC_USER", "postgres"),
                System.getenv().getOrDefault("PAYMENTS_IT_JDBC_PASSWORD", "")));
        for (String table : new String[]{"payment_refund_history", "payment_refunds", "payment_review_case_log",
                "payment_review_cases", "payment_transactions", "fraud_reviews", "payment_intents"}) {
            jdbc.update("DELETE FROM payments." + table);
        }
        jdbc.update("""
                INSERT INTO payments.payment_intents (id, clinic_id, doctor_staff_id, appointment_request_id, patient_id,
                    patient_hmac, channel, status, amount_cents, pey_charge_id, expires_at)
                VALUES (?, ?, gen_random_uuid(), gen_random_uuid(), gen_random_uuid(), repeat('a', 64), 'QR', 'ISSUED',
                    15000, 'chg_1', '2026-12-14T16:00:00Z')
                """, INTENT, CLINIC);
        ledger = new JdbcPaymentLedger(jdbc);
        cases = new JdbcReviewCases(jdbc);
        intents = new JdbcPaymentIntents(jdbc);
    }

    private static PaymentTransaction tx(String id, long amount, TransactionClass cls) {
        return new PaymentTransaction(id, INTENT, CLINIC, "chg_1", amount, "MXN", PAID_AT, cls, LedgerSource.WEBHOOK);
    }

    @Test
    void ledgerIsIdempotentByTransactionAndHoldsOnePrimaryPerIntent() {
        assertEquals(LedgerAppendResult.APPENDED, ledger.append(tx("tx_1", 15_000, TransactionClass.PRIMARY)));
        assertEquals(LedgerAppendResult.ALREADY_RECORDED, ledger.append(tx("tx_1", 15_000, TransactionClass.PRIMARY)));
        assertEquals(LedgerAppendResult.PRIMARY_TAKEN, ledger.append(tx("tx_2", 15_000, TransactionClass.PRIMARY)));
        assertEquals(LedgerAppendResult.APPENDED, ledger.append(tx("tx_2", 15_000, TransactionClass.DUPLICATE)));
        assertThrows(LedgerImmutableFieldMismatchException.class,
                () -> ledger.append(tx("tx_1", 99, TransactionClass.PRIMARY)));
        assertEquals(2, ledger.findByIntent(INTENT).size());
        assertEquals("tx_1", ledger.findPrimary(INTENT).orElseThrow().transactionId());
    }

    @Test
    void casesAreUniquePerTransactionAndTypeAndAReplayNeverWritesTwice() {
        ledger.append(tx("tx_2", 15_000, TransactionClass.DUPLICATE));
        UUID first = UUID.randomUUID();
        var opened = cases.openIfAbsent(ReviewCase.open(first, CLINIC, INTENT, "tx_2", ReviewCaseType.DUPLICATE, null, PAID_AT),
                CaseLogEntry.opened(first, ReviewCaseType.DUPLICATE, null, PAID_AT));
        UUID second = UUID.randomUUID();
        var replay = cases.openIfAbsent(ReviewCase.open(second, CLINIC, INTENT, "tx_2", ReviewCaseType.DUPLICATE, null, PAID_AT),
                CaseLogEntry.opened(second, ReviewCaseType.DUPLICATE, null, PAID_AT));

        assertTrue(opened.created());
        assertFalse(replay.created());
        assertEquals(first, replay.reviewCase().id());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM payments.payment_review_case_log", Integer.class));
    }

    @Test
    void intentCompareAndSetAllowsOnlyOneWinnerAndLockAndFindResolvesThePrimary() {
        ledger.append(tx("tx_1", 15_000, TransactionClass.PRIMARY));

        IntentSnapshot snapshot = intents.lockAndFind(INTENT).orElseThrow();
        assertEquals("tx_1", snapshot.primaryTransactionId());
        assertTrue(intents.compareAndSetStatus(INTENT, PaymentIntentStatus.ISSUED, PaymentIntentStatus.REVIEW_REQUIRED));
        assertFalse(intents.compareAndSetStatus(INTENT, PaymentIntentStatus.ISSUED, PaymentIntentStatus.REVIEW_REQUIRED));
    }

    @Test
    void overrideToPaidNeedsASettledPaymentAndFillsThePaidColumnsFromTheLedger() {
        jdbc.update("UPDATE payments.payment_intents SET status = 'REVIEW_REQUIRED' WHERE id = ?", INTENT);
        assertFalse(intents.overrideReviewToPaid(INTENT), "sin pago liquidado no hay override (O-Q)");
        assertEquals(1, intents.findReviewRequiredWithoutCase(10).size());

        ledger.append(tx("tx_1", 15_000, TransactionClass.PRIMARY));
        assertTrue(intents.overrideReviewToPaid(INTENT));
        assertFalse(intents.overrideReviewToPaid(INTENT), "el segundo override pierde el compare-and-set");

        IntentSnapshot paid = intents.lockAndFind(INTENT).orElseThrow();
        assertEquals(PaymentIntentStatus.PAID, paid.status());
        assertEquals(15_000L, paid.paidAmountCents());
        assertEquals(PAID_AT, paid.paidAt());
    }

    @Test
    void aCaseWithMoneyDoesNotResolveWithoutDispositionAndTheLogKeepsInsertionOrder() {
        ledger.append(tx("tx_1", 15_000, TransactionClass.PRIMARY));
        UUID id = UUID.randomUUID();
        cases.openIfAbsent(ReviewCase.open(id, CLINIC, INTENT, "tx_1", ReviewCaseType.SLOT_LOST, null, PAID_AT),
                CaseLogEntry.opened(id, ReviewCaseType.SLOT_LOST, null, PAID_AT));

        assertFalse(cases.resolve(id, PAID_AT, "nota de resolucion"));
        assertTrue(cases.setDisposition(id, com.jclinical.payments.domain.review.AccountingDisposition.REFUND));
        assertTrue(cases.resolve(id, PAID_AT, "nota de resolucion"));
        assertFalse(cases.resolve(id, PAID_AT, "nota de resolucion"));
        cases.appendLog(new CaseLogEntry(id, "RESOLVED", null, "ADMIN", "OPEN", "RESOLVED", "nota", PAID_AT));

        assertEquals(List.of("OPENED", "RESOLVED"), cases.log(id).stream().map(CaseLogEntry::action).toList());
        assertTrue(cases.findOpenByClinic(CLINIC, 10).isEmpty());
    }
}
