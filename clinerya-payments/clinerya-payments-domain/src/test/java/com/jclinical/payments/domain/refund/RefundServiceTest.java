package com.jclinical.payments.domain.refund;

import com.jclinical.payments.domain.ledger.LedgerSource;
import com.jclinical.payments.domain.ledger.PaymentTransaction;
import com.jclinical.payments.domain.ledger.TransactionClass;
import com.jclinical.payments.domain.review.CaseActor;
import com.jclinical.payments.domain.review.NotAuthorizedException;
import com.jclinical.payments.domain.testsupport.InMemoryPaymentsStore;
import com.jclinical.payments.domain.testsupport.InMemoryRefunds;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static com.jclinical.payments.domain.testsupport.Fixtures.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Reembolsos fuera del ledger: llave idempotente, tope acumulado y estados por CAS. */
class RefundServiceTest {

    private static final CaseActor ADMIN = new CaseActor(UUID.fromString("70000000-0000-0000-0000-000000000001"), true);
    private static final CaseActor STAFF = new CaseActor(UUID.fromString("70000000-0000-0000-0000-000000000002"), false);

    private final InMemoryPaymentsStore ledger = new InMemoryPaymentsStore();
    private final InMemoryRefunds refunds = new InMemoryRefunds(ledger);
    private final AtomicInteger ids = new AtomicInteger();
    private RefundService service;

    @BeforeEach
    void setUp() {
        ledger.ledger.put("tx_1", new PaymentTransaction("tx_1", INTENT, CLINIC, CHARGE, 10_000, "MXN",
                EXPIRES_AT.minusSeconds(60), TransactionClass.PRIMARY, LedgerSource.WEBHOOK));
        service = new RefundService(refunds, ledger, Clock.fixed(NOW, ZoneOffset.UTC), () -> new UUID(1, ids.incrementAndGet()));
    }

    private RefundRequest request(String key, long cents) {
        return new RefundRequest(key, "tx_1", cents, "MXN", "ref-banco-001");
    }

    @Test
    void aRefundIsRegisteredAsRequestedWithItsHistory() {
        RefundResult result = service.register(request("k1", 4_000), ADMIN);

        assertTrue(result.created());
        PaymentRefund refund = result.refund();
        assertEquals(RefundStatus.REQUESTED, refund.status());
        assertEquals(4_000, refund.amountCents());
        assertEquals(ADMIN.staffId(), refund.actorStaffId());
        assertEquals(NOW, refund.refundedAt());
        assertEquals(1, refunds.history(refund.refundId()).size());
    }

    @Test
    void theSameKeyAndFieldsIsAReplayNotASecondRefund() {
        service.register(request("k1", 4_000), ADMIN);
        RefundResult replay = service.register(request("k1", 4_000), ADMIN);

        assertFalse(replay.created());
        assertEquals(1, refunds.refunds.size());
        assertEquals(1, refunds.history.size());
    }

    @Test
    void theSameKeyWithDifferentFieldsFailsExplicitly() {
        service.register(request("k1", 4_000), ADMIN);

        assertThrows(RefundIdempotencyConflictException.class, () -> service.register(request("k1", 5_000), ADMIN));
        assertEquals(1, refunds.refunds.size());
    }

    @Test
    void cumulativeRefundsCanReachTheChargeButNeverExceedIt() {
        service.register(request("k1", 6_000), ADMIN);
        service.register(request("k2", 4_000), ADMIN);

        assertThrows(RefundExceedsChargeException.class, () -> service.register(request("k3", 1), ADMIN));
        assertEquals(10_000, refunds.sumActiveRefunds("tx_1"));
    }

    @Test
    void aSingleRefundAboveTheChargeIsRejected() {
        assertThrows(RefundExceedsChargeException.class, () -> service.register(request("k1", 10_001), ADMIN));
        assertTrue(refunds.refunds.isEmpty());
    }

    @Test
    void failedRefundsFreeTheirAmountForANewAttempt() {
        UUID id = service.register(request("k1", 10_000), ADMIN).refund().refundId();
        service.markFailed(id, ADMIN, "banco rechazó");

        assertEquals(RefundStatus.FAILED, refunds.refunds.get(id).status());
        assertTrue(service.register(request("k2", 10_000), ADMIN).created());
    }

    @Test
    void completingNeedsAnExternalReferenceAndOnlyWorksFromRequested() {
        UUID id = service.register(new RefundRequest("k1", "tx_1", 3_000, "MXN", null), ADMIN).refund().refundId();

        assertThrows(IllegalArgumentException.class, () -> service.markCompleted(id, ADMIN, " "));
        service.markCompleted(id, ADMIN, "comprobante-77");

        PaymentRefund done = refunds.refunds.get(id);
        assertEquals(RefundStatus.COMPLETED, done.status());
        assertEquals("comprobante-77", done.externalReference());
        assertEquals(2, refunds.history(id).size());
        assertThrows(IllegalStateException.class, () -> service.markCompleted(id, ADMIN, "otra"));
        assertThrows(IllegalStateException.class, () -> service.markFailed(id, ADMIN, "nota"));
    }

    @Test
    void onlyAdministratorsMoveMoney() {
        assertThrows(NotAuthorizedException.class, () -> service.register(request("k1", 1), STAFF));
        UUID id = service.register(request("k2", 1), ADMIN).refund().refundId();
        assertThrows(NotAuthorizedException.class, () -> service.markCompleted(id, STAFF, "x"));
        assertThrows(NotAuthorizedException.class, () -> service.markFailed(id, STAFF, "x"));
    }

    @Test
    void invalidRequestsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> request("k", 0));
        assertThrows(IllegalArgumentException.class, () -> request(" ", 5));
        assertThrows(IllegalArgumentException.class, () -> new RefundRequest("k", "tx_1", 5, "mxn", null));
        assertThrows(RefundTransactionNotFoundException.class,
                () -> service.register(new RefundRequest("k", "tx_nope", 5, "MXN", null), ADMIN));
        assertThrows(IllegalArgumentException.class,
                () -> service.register(new RefundRequest("k", "tx_1", 5, "USD", null), ADMIN));
    }

    @Test
    void duplicateAndLateTransactionsCanBeRefundedToo() {
        ledger.ledger.put("tx_2", new PaymentTransaction("tx_2", INTENT, CLINIC, CHARGE, 10_000, "MXN",
                EXPIRES_AT.minusSeconds(30), TransactionClass.DUPLICATE, LedgerSource.WEBHOOK));

        assertTrue(service.register(new RefundRequest("k1", "tx_2", 10_000, "MXN", null), ADMIN).created());
    }

    @Test
    void reconciliationFlagsAnyTransactionRefundedBeyondTheCharge() {
        service.register(request("k1", 10_000), ADMIN);
        assertTrue(service.reconcile("tx_1").consistent());
        assertTrue(service.findOverRefunded().isEmpty());

        // un reembolso insertado fuera del servicio (p. ej. a mano en base) rompe el tope y la conciliación lo ve
        UUID rogue = UUID.randomUUID();
        refunds.insert(new PaymentRefund(rogue, "k-rogue", "tx_1", 1, "MXN", NOW, null, ADMIN.staffId(), RefundStatus.REQUESTED),
                new RefundHistoryEntry(rogue, RefundStatus.REQUESTED, ADMIN.staffId(), "x", NOW));

        RefundReconciliation report = service.reconcile("tx_1");
        assertFalse(report.consistent());
        assertEquals(10_000, report.chargedCents());
        assertEquals(10_001, report.refundedCents());
        assertEquals(java.util.List.of("tx_1"), service.findOverRefunded());
    }
}
