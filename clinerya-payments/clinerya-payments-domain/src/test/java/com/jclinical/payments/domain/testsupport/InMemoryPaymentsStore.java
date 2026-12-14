package com.jclinical.payments.domain.testsupport;

import com.jclinical.payments.domain.intent.IntentSnapshot;
import com.jclinical.payments.domain.intent.PaymentIntentPort;
import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import com.jclinical.payments.domain.ledger.LedgerAppendResult;
import com.jclinical.payments.domain.ledger.LedgerImmutableFieldMismatchException;
import com.jclinical.payments.domain.ledger.PaymentLedgerPort;
import com.jclinical.payments.domain.ledger.PaymentTransaction;
import com.jclinical.payments.domain.ledger.TransactionClass;
import com.jclinical.payments.domain.review.AccountingDisposition;
import com.jclinical.payments.domain.review.CaseLogEntry;
import com.jclinical.payments.domain.review.CaseOpenResult;
import com.jclinical.payments.domain.review.ReviewCase;
import com.jclinical.payments.domain.review.ReviewCasePort;
import com.jclinical.payments.domain.review.ReviewCaseStatus;
import com.jclinical.payments.domain.tx.Atomic;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Doble de prueba en memoria de los puertos de intents, ledger y casos. Imita las garantías de la
 * base: transaction_id único, un solo PRIMARY por intent, un caso por llave natural, y una
 * transacción que revierte todo si el trabajo lanza ({@link #run}).
 */
public class InMemoryPaymentsStore implements PaymentLedgerPort, PaymentIntentPort, ReviewCasePort, Atomic {

    public final Map<UUID, IntentSnapshot> intents = new LinkedHashMap<>();
    public final Map<String, PaymentTransaction> ledger = new LinkedHashMap<>();
    public final Map<UUID, ReviewCase> cases = new LinkedHashMap<>();
    public final List<CaseLogEntry> caseLog = new ArrayList<>();
    public Runnable beforeAppend = () -> { };
    public Runnable beforeCas = () -> { };
    public Runnable beforeOverride = () -> { };
    public int appendCalls;

    public void put(IntentSnapshot intent) {
        intents.put(intent.id(), intent);
    }

    // ---- Atomic ----
    @Override
    public <T> T run(Supplier<T> work) {
        Map<UUID, IntentSnapshot> i = new LinkedHashMap<>(intents);
        Map<String, PaymentTransaction> l = new LinkedHashMap<>(ledger);
        Map<UUID, ReviewCase> c = new LinkedHashMap<>(cases);
        List<CaseLogEntry> log = new ArrayList<>(caseLog);
        try {
            return work.get();
        } catch (RuntimeException ex) {
            intents.clear(); intents.putAll(i);
            ledger.clear(); ledger.putAll(l);
            cases.clear(); cases.putAll(c);
            caseLog.clear(); caseLog.addAll(log);
            throw ex;
        }
    }

    // ---- ledger ----
    @Override
    public LedgerAppendResult append(PaymentTransaction tx) {
        appendCalls++;
        Runnable hook = beforeAppend;
        beforeAppend = () -> { };
        hook.run();
        PaymentTransaction existing = ledger.get(tx.transactionId());
        if (existing != null) {
            List<String> diff = existing.differingImmutableFields(tx);
            if (!diff.isEmpty()) {
                throw new LedgerImmutableFieldMismatchException(tx.transactionId(), diff);
            }
            return LedgerAppendResult.ALREADY_RECORDED;
        }
        if (tx.transactionClass() == TransactionClass.PRIMARY && findPrimary(tx.intentId()).isPresent()) {
            return LedgerAppendResult.PRIMARY_TAKEN;
        }
        ledger.put(tx.transactionId(), tx);
        return LedgerAppendResult.APPENDED;
    }

    @Override
    public Optional<PaymentTransaction> find(String transactionId) {
        return Optional.ofNullable(ledger.get(transactionId));
    }

    @Override
    public Optional<PaymentTransaction> findPrimary(UUID intentId) {
        return ledger.values().stream()
                .filter(t -> t.intentId().equals(intentId) && t.transactionClass() == TransactionClass.PRIMARY)
                .findFirst();
    }

    @Override
    public List<PaymentTransaction> findByIntent(UUID intentId) {
        return ledger.values().stream().filter(t -> t.intentId().equals(intentId)).toList();
    }

    // ---- intents ----
    @Override
    public Optional<IntentSnapshot> lockAndFind(UUID intentId) {
        IntentSnapshot stored = intents.get(intentId);
        if (stored == null) {
            return Optional.empty();
        }
        String primary = findPrimary(intentId).map(PaymentTransaction::transactionId).orElse(stored.primaryTransactionId());
        return Optional.of(stored.withPrimaryTransactionId(primary));
    }

    @Override
    public boolean compareAndSetStatus(UUID intentId, PaymentIntentStatus expected, PaymentIntentStatus next) {
        Runnable hook = beforeCas;
        beforeCas = () -> { };
        hook.run();
        IntentSnapshot current = intents.get(intentId);
        if (current == null || current.status() != expected) {
            return false;
        }
        intents.put(intentId, current.withStatus(next));
        return true;
    }

    @Override
    public boolean compareAndSetStatus(UUID intentId, PaymentIntentStatus expected, PaymentIntentStatus next,
            String failureReason) {
        if (!compareAndSetStatus(intentId, expected, next)) {
            return false;
        }
        intents.put(intentId, intents.get(intentId).withFailureReason(failureReason));
        return true;
    }

    @Override
    public boolean overrideReviewToPaid(UUID intentId) {
        Runnable hook = beforeOverride;
        beforeOverride = () -> { };
        hook.run();
        IntentSnapshot current = intents.get(intentId);
        if (current == null || current.status() != PaymentIntentStatus.REVIEW_REQUIRED) {
            return false;
        }
        Optional<PaymentTransaction> primary = findPrimary(intentId);
        boolean columns = current.paidAt() != null && current.paidAmountCents() != null;
        if (!columns && primary.isEmpty()) {
            return false;
        }
        IntentSnapshot paid = current.withStatus(PaymentIntentStatus.PAID);
        if (!columns) {
            paid = paid.withPayment(primary.get().transactionId(), primary.get().amountCents(), primary.get().paidAt());
        }
        intents.put(intentId, paid);
        return true;
    }

    @Override
    public List<IntentSnapshot> findReviewRequiredWithoutCase(int limit) {
        return intents.values().stream()
                .filter(i -> i.status() == PaymentIntentStatus.REVIEW_REQUIRED)
                .filter(i -> cases.values().stream().noneMatch(c -> c.intentId().equals(i.id())))
                .limit(limit)
                .map(i -> lockAndFind(i.id()).orElseThrow())
                .toList();
    }

    // ---- cases ----
    @Override
    public CaseOpenResult openIfAbsent(ReviewCase newCase, CaseLogEntry openedEntry) {
        Optional<ReviewCase> existing = cases.values().stream().filter(c -> sameNaturalKey(c, newCase)).findFirst();
        if (existing.isPresent()) {
            return new CaseOpenResult(existing.get(), false);
        }
        cases.put(newCase.id(), newCase);
        caseLog.add(openedEntry);
        return new CaseOpenResult(newCase, true);
    }

    private static boolean sameNaturalKey(ReviewCase a, ReviewCase b) {
        if (a.transactionId() != null || b.transactionId() != null) {
            return a.transactionId() != null && a.transactionId().equals(b.transactionId()) && a.type() == b.type();
        }
        return a.intentId().equals(b.intentId()) && a.type() == b.type();
    }

    @Override
    public Optional<ReviewCase> findById(UUID caseId) {
        return Optional.ofNullable(cases.get(caseId));
    }

    @Override
    public List<ReviewCase> findByTransaction(String transactionId) {
        return cases.values().stream().filter(c -> transactionId.equals(c.transactionId())).toList();
    }

    @Override
    public boolean setDisposition(UUID caseId, AccountingDisposition disposition) {
        ReviewCase c = cases.get(caseId);
        if (c == null || c.status() != ReviewCaseStatus.OPEN) {
            return false;
        }
        cases.put(caseId, new ReviewCase(c.id(), c.clinicId(), c.intentId(), c.transactionId(), c.type(), c.status(),
                disposition, c.note(), c.openedAt(), c.resolvedAt(), c.resolutionNote()));
        return true;
    }

    @Override
    public boolean resolve(UUID caseId, Instant at, String resolutionNote) {
        ReviewCase c = cases.get(caseId);
        if (c == null || c.status() != ReviewCaseStatus.OPEN || resolutionNote == null
                || (c.transactionId() != null && c.disposition() == null)) {
            return false;   // imita ck_payment_review_cases_resolved
        }
        cases.put(caseId, new ReviewCase(c.id(), c.clinicId(), c.intentId(), c.transactionId(), c.type(),
                ReviewCaseStatus.RESOLVED, c.disposition(), c.note(), c.openedAt(), at, resolutionNote));
        return true;
    }

    @Override
    public void appendLog(CaseLogEntry entry) {
        caseLog.add(entry);
    }

    @Override
    public List<CaseLogEntry> log(UUID caseId) {
        return caseLog.stream().filter(e -> e.caseId().equals(caseId)).toList();
    }

    @Override
    public List<ReviewCase> findOpenByClinic(UUID clinicId, int limit) {
        return cases.values().stream().filter(c -> c.clinicId().equals(clinicId) && c.status() == ReviewCaseStatus.OPEN)
                .limit(limit).toList();
    }

    public List<ReviewCase> casesOf(UUID intentId) {
        return cases.values().stream().filter(c -> c.intentId().equals(intentId)).toList();
    }

    public static Instant at(String iso) {
        return Instant.parse(iso);
    }
}
