package com.jclinical.payments.domain.ledger;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static com.jclinical.payments.domain.testsupport.Fixtures.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PaymentTransactionTest {

    private static PaymentTransaction tx(String id, long amount, String currency, Instant paidAt, TransactionClass cls,
                                         LedgerSource source) {
        return new PaymentTransaction(id, INTENT, CLINIC, CHARGE, amount, currency, paidAt, cls, source);
    }

    private static final Instant PAID_AT = Instant.parse("2026-12-14T15:00:00Z");

    @Test
    void validatesItsFields() {
        assertThrows(IllegalArgumentException.class, () -> tx(" ", 1, "MXN", PAID_AT, TransactionClass.PRIMARY, LedgerSource.WEBHOOK));
        assertThrows(IllegalArgumentException.class, () -> tx("t", -1, "MXN", PAID_AT, TransactionClass.PRIMARY, LedgerSource.WEBHOOK));
        assertThrows(IllegalArgumentException.class, () -> tx("t", 1, "mxn", PAID_AT, TransactionClass.PRIMARY, LedgerSource.WEBHOOK));
        assertThrows(NullPointerException.class, () -> tx("t", 1, "MXN", null, TransactionClass.PRIMARY, LedgerSource.WEBHOOK));
        assertThrows(NullPointerException.class, () -> tx("t", 1, "MXN", PAID_AT, null, LedgerSource.WEBHOOK));
        assertThrows(NullPointerException.class, () -> new PaymentTransaction("t", null, CLINIC, CHARGE, 1, "MXN", PAID_AT, TransactionClass.PRIMARY, LedgerSource.WEBHOOK));
    }

    @Test
    void classAndSourceAreNotImmutableComparisonFields() {
        PaymentTransaction a = tx("t", 100, "MXN", PAID_AT, TransactionClass.PRIMARY, LedgerSource.WEBHOOK);
        PaymentTransaction b = tx("t", 100, "MXN", PAID_AT, TransactionClass.DUPLICATE, LedgerSource.REPROCESS_INBOX);
        assertTrue(a.differingImmutableFields(b).isEmpty());
    }

    @Test
    void everyImmutableFieldIsComparedAndNamed() {
        PaymentTransaction base = tx("t", 100, "MXN", PAID_AT, TransactionClass.PRIMARY, LedgerSource.WEBHOOK);
        PaymentTransaction other = new PaymentTransaction("t", UUID.randomUUID(), UUID.randomUUID(), "chg_x", 101, "USD",
                PAID_AT.plusSeconds(1), TransactionClass.PRIMARY, LedgerSource.WEBHOOK);

        assertEquals(List.of("intentId", "clinicId", "chargeId", "amountCents", "currency", "paidAt"),
                base.differingImmutableFields(other));
    }

    @Test
    void theMismatchErrorNamesTheFieldsButNeverTheirValues() {
        LedgerImmutableFieldMismatchException error =
                new LedgerImmutableFieldMismatchException("tx_77", List.of("amountCents", "paidAt"));
        assertTrue(error.getMessage().contains("tx_77"));
        assertTrue(error.getMessage().contains("amountCents"));
        assertEquals(List.of("amountCents", "paidAt"), error.fields());
    }
}
