package com.jclinical.payments.domain.ledger;

import com.jclinical.payments.domain.conflict.HardConflictService;
import com.jclinical.payments.domain.agenda.HoldStatus;
import com.jclinical.payments.domain.agenda.HoldView;
import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import com.jclinical.payments.domain.review.ReviewCaseType;
import com.jclinical.payments.domain.testsupport.InMemoryPaymentsStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static com.jclinical.payments.domain.testsupport.Fixtures.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Reproceso de la bandeja M3 hacia el ledger: reutiliza B14 y respeta F-09. */
class LedgerReprocessServiceTest {

    private final InMemoryPaymentsStore store = new InMemoryPaymentsStore();
    private final List<InboxTransaction> inbox = new ArrayList<>();
    private LedgerReprocessService service;

    @BeforeEach
    void setUp() {
        HardConflictService conflicts = new HardConflictService(store, store, store,
                id -> new HoldView(HOLD, HoldStatus.ACTIVE, NOW.plusSeconds(600)), store,
                Clock.fixed(NOW, ZoneOffset.UTC), UUID::randomUUID);
        service = new LedgerReprocessService(batch -> inbox.stream().limit(batch).toList(), conflicts);
        store.put(intent(PaymentIntentStatus.RISK_PENDING));
    }

    private static InboxTransaction row(String webhookId, String status, String tx, Instant paidAt, Long amount) {
        return new InboxTransaction(webhookId, status, tx, INTENT, CHARGE, amount, "MXN", paidAt);
    }

    @Test
    void theFirstTransactionBecomesPrimaryAndTheSecondOneARecordedDuplicateWithItsCase() {
        inbox.add(row("w1", "PROCESSED", "tx_1", EXPIRES_AT.minusSeconds(60), AMOUNT));
        inbox.add(row("w2", "RECEIVED", "tx_2", EXPIRES_AT.minusSeconds(30), AMOUNT));

        ReprocessReport report = service.reprocess(100);

        assertEquals(2, report.recorded());
        assertEquals(TransactionClass.PRIMARY, store.ledger.get("tx_1").transactionClass());
        assertEquals(TransactionClass.DUPLICATE, store.ledger.get("tx_2").transactionClass());
        assertEquals(ReviewCaseType.DUPLICATE, store.findByTransaction("tx_2").get(0).type());
        assertTrue(store.findByTransaction("tx_1").isEmpty());
    }

    @Test
    void inboxRowsMarkedDuplicateAreRenotificationsAndAreIgnored() {
        inbox.add(row("w1", "PROCESSED", "tx_1", EXPIRES_AT.minusSeconds(60), AMOUNT));
        inbox.add(row("w1b", "DUPLICATE", "tx_1", EXPIRES_AT.minusSeconds(60), AMOUNT));

        ReprocessReport report = service.reprocess(100);

        assertEquals(1, report.recorded());
        assertEquals(1, report.ignoredRenotifications());
        assertEquals(1, store.ledger.size());
        assertTrue(store.cases.isEmpty());
    }

    @Test
    void aDifferentTransactionIdIsNeverIgnoredEvenIfItsRowCameLater() {
        inbox.add(row("w1", "PROCESSED", "tx_1", EXPIRES_AT.minusSeconds(60), AMOUNT));
        inbox.add(row("w9", "RECEIVED", "tx_9", EXPIRES_AT.minusSeconds(10), AMOUNT));

        service.reprocess(100);

        assertEquals(ReviewCaseType.DUPLICATE, store.findByTransaction("tx_9").get(0).type());
    }

    @Test
    void rowsThatLackDataAreReportedNeverInventedOrRecorded() {
        inbox.add(row("w1", "RECEIVED", "tx_1", null, AMOUNT));
        inbox.add(row("w2", "RECEIVED", "tx_2", EXPIRES_AT.minusSeconds(60), null));
        inbox.add(new InboxTransaction("w3", "RECEIVED", "tx_3", null, CHARGE, AMOUNT, "MXN", EXPIRES_AT.minusSeconds(60)));
        inbox.add(new InboxTransaction("w4", "RECEIVED", "tx_4", INTENT, CHARGE, AMOUNT, null, EXPIRES_AT.minusSeconds(60)));

        ReprocessReport report = service.reprocess(100);

        assertEquals(0, report.recorded());
        assertEquals(3, report.skippedIncomplete());
        assertEquals(1, report.skippedWithoutIntent());
        assertTrue(store.ledger.isEmpty());
    }

    @Test
    void reprocessingTwiceIsIdempotent() {
        inbox.add(row("w1", "PROCESSED", "tx_1", EXPIRES_AT.minusSeconds(60), AMOUNT));
        inbox.add(row("w2", "RECEIVED", "tx_2", EXPIRES_AT.minusSeconds(30), AMOUNT));
        service.reprocess(100);
        List<PaymentTransaction> before = List.copyOf(store.ledger.values());
        int cases = store.cases.size();

        ReprocessReport second = service.reprocess(100);

        assertEquals(before, List.copyOf(store.ledger.values()));
        assertEquals(cases, store.cases.size());
        assertEquals(0, second.recorded());
        assertEquals(2, second.alreadyRecorded());
    }

    @Test
    void aRowThatConflictsWithTheLedgerIsReportedAsFailedAndTheBatchContinues() {
        service.reprocess(100);
        inbox.add(row("w1", "PROCESSED", "tx_1", EXPIRES_AT.minusSeconds(60), AMOUNT));
        service.reprocess(100);
        inbox.clear();
        inbox.add(row("w1x", "RECEIVED", "tx_1", EXPIRES_AT.minusSeconds(60), AMOUNT + 1));
        inbox.add(row("w2", "RECEIVED", "tx_2", EXPIRES_AT.minusSeconds(30), AMOUNT));

        ReprocessReport report = service.reprocess(100);

        assertEquals(1, report.failed());
        assertEquals(List.of("tx_1"), report.failedTransactionIds());
        assertEquals(1, report.recorded());
        assertTrue(store.ledger.containsKey("tx_2"));
    }

    @Test
    void whicheverOrderTheInboxIsReadExactlyOnePrimaryAndTheRestDuplicates() {
        List<String> txs = List.of("tx_a", "tx_b", "tx_c");
        List<List<String>> permutations = List.of(
                List.of("tx_a", "tx_b", "tx_c"), List.of("tx_a", "tx_c", "tx_b"), List.of("tx_b", "tx_a", "tx_c"),
                List.of("tx_b", "tx_c", "tx_a"), List.of("tx_c", "tx_a", "tx_b"), List.of("tx_c", "tx_b", "tx_a"));
        for (List<String> order : permutations) {
            InMemoryPaymentsStore s = new InMemoryPaymentsStore();
            s.put(intent(PaymentIntentStatus.ISSUED));
            List<InboxTransaction> rows = order.stream()
                    .map(tx -> row("w_" + tx, "RECEIVED", tx, EXPIRES_AT.minusSeconds(60), AMOUNT)).toList();
            new LedgerReprocessService(batch -> rows,
                    new HardConflictService(s, s, s, id -> new HoldView(HOLD, HoldStatus.ACTIVE, NOW.plusSeconds(1)), s,
                            Clock.fixed(NOW, ZoneOffset.UTC), UUID::randomUUID)).reprocess(100);

            assertEquals(txs.size(), s.ledger.size(), order.toString());
            assertEquals(1, s.ledger.values().stream().filter(t -> t.transactionClass() == TransactionClass.PRIMARY).count(), order.toString());
            assertEquals(txs.size() - 1, s.cases.size(), order.toString());
        }
    }
}
