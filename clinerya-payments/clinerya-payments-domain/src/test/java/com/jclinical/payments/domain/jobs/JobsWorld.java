package com.jclinical.payments.domain.jobs;

import com.jclinical.payments.domain.account.PeyAccountNotConfiguredException;
import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import com.jclinical.payments.domain.pey.PeyCharge;
import com.jclinical.payments.domain.pey.PeyChargeLookupResult;
import com.jclinical.payments.domain.pey.PeyChargeMode;
import com.jclinical.payments.domain.pey.PeyChargeRequest;
import com.jclinical.payments.domain.pey.PeyChargeResult;
import com.jclinical.payments.domain.pey.PeyClient;
import com.jclinical.payments.domain.pey.PeyClientProvider;
import com.jclinical.payments.domain.pey.PeyPayment;
import com.jclinical.payments.domain.tx.Atomic;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/** Dobles en memoria de B12: ningun puerto toca una base ni a Pey. */
final class JobsWorld {

    static final Instant NOW = Instant.parse("2026-12-14T15:00:00Z");
    static final UUID CLINIC = UUID.fromString("20000000-0000-0000-0000-000000000001");

    final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    final JobsSettings settings = JobsSettings.defaults();
    final FakeStore store = new FakeStore();
    final FakePey pey = new FakePey();
    final Map<UUID, PeyClient> clientsByClinic = new HashMap<>(Map.of(CLINIC, pey));
    final PeyClientProvider clients = new PeyClientProvider() {
        @Override
        public PeyClient forClinic(UUID clinicId) {
            PeyClient client = clientsByClinic.get(clinicId);
            if (client == null) {
                throw new PeyAccountNotConfiguredException(clinicId);
            }
            return client;
        }

        @Override
        public void invalidate(UUID clinicId) {
            throw new UnsupportedOperationException();
        }
    };
    final RecordingEvents events = new RecordingEvents();
    final RecordingMonitor monitor = new RecordingMonitor();
    final FakeFormalCases formalCases = new FakeFormalCases();
    final RollbackAtomic atomic = new RollbackAtomic(store);

    PaymentJobsService service() {
        return new PaymentJobsService(store, clients, events, formalCases, monitor, atomic, settings, clock);
    }

    /** Agrega un intent con el estado y la antiguedad pedidos (la antiguedad es la de {@code updated_at}). */
    JobIntent intent(PaymentIntentStatus status, Duration age, String chargeId, Instant expiresAt) {
        JobIntent intent = new JobIntent(UUID.randomUUID(), CLINIC, UUID.randomUUID(), 1, status, PeyChargeMode.QR,
                chargeId, expiresAt, NOW.minus(age));
        store.intents.put(intent.id(), intent);
        return intent;
    }

    JobIntent status(UUID id) {
        return store.intents.get(id);
    }

    // ------------------------------------------------------------------------------------------------------

    static final class FakeStore implements PaymentJobsStore {
        final Map<UUID, JobIntent> intents = new LinkedHashMap<>();
        final Map<UUID, String> reasons = new HashMap<>();
        final List<UUID> blocked = new ArrayList<>();
        final List<String> knownTransactions = new ArrayList<>();
        final List<MissedPayment> missed = new ArrayList<>();
        /** Si es verdadero, {@link #findStale} ignora el corte: prueba que el dominio vuelve a comprobarlo. */
        boolean ignoreCutoff;
        /** Intents cuyo CAS pierde (otra instancia o B8/B9 ganaron). */
        final List<UUID> casLost = new ArrayList<>();
        final Map<PaymentIntentStatus, StatusStat> stats = new EnumMap<>(PaymentIntentStatus.class);
        OrphanClosure lastOrphanClosure;
        RuntimeException failOnFind;

        @Override
        public List<JobIntent> findStale(PaymentIntentStatus status, Instant updatedBefore, int limit) {
            if (failOnFind != null) {
                throw failOnFind;
            }
            return intents.values().stream()
                    .filter(i -> i.status() == status && (ignoreCutoff || i.updatedAt().isBefore(updatedBefore)))
                    .sorted(java.util.Comparator.comparing(JobIntent::updatedAt)).limit(limit).toList();
        }

        @Override
        public List<JobIntent> findIssuedExpiredBefore(Instant expiresBefore, int limit) {
            return intents.values().stream()
                    .filter(i -> i.status() == PaymentIntentStatus.ISSUED && i.expiresAt() != null
                            && (ignoreCutoff || i.expiresAt().isBefore(expiresBefore)))
                    .sorted(java.util.Comparator.comparing(JobIntent::expiresAt)).limit(limit).toList();
        }

        @Override
        public boolean transition(UUID intentId, PaymentIntentStatus expected, PaymentIntentStatus next, String reason) {
            JobIntent current = intents.get(intentId);
            if (casLost.contains(intentId) || current == null || current.status() != expected) {
                return false;
            }
            intents.put(intentId, current.withStatus(next, NOW));
            reasons.put(intentId, reason);
            return true;
        }

        @Override
        public boolean closeOrphan(UUID intentId, PaymentIntentStatus expected, PaymentIntentStatus next, String reason,
                                   Instant staleBefore, Instant now) {
            lastOrphanClosure = new OrphanClosure(intentId, expected, next, reason, staleBefore, now);
            return transition(intentId, expected, next, reason);
        }

        @Override
        public boolean hasUnresolvedInbox(UUID intentId, String chargeId) {
            return blocked.contains(intentId);
        }

        @Override
        public boolean recordMissedPayment(MissedPayment payment) {
            if (knownTransactions.contains(payment.transactionId())) {
                return false;
            }
            knownTransactions.add(payment.transactionId());
            missed.add(payment);
            return true;
        }

        @Override
        public Map<PaymentIntentStatus, StatusStat> statusStats() {
            return stats;
        }

        Map<UUID, JobIntent> snapshot() {
            return new LinkedHashMap<>(intents);
        }

        void restore(Map<UUID, JobIntent> copy) {
            intents.clear();
            intents.putAll(copy);
        }
    }

    record OrphanClosure(UUID intentId, PaymentIntentStatus expected, PaymentIntentStatus next, String reason,
                         Instant staleBefore, Instant now) {}

    static final class FakePey implements PeyClient {
        final Map<String, PeyChargeLookupResult> results = new HashMap<>();
        final List<String> lookups = new ArrayList<>();
        final List<PeyChargeMode> modes = new ArrayList<>();
        RuntimeException failure;

        @Override
        public PeyChargeResult createCharge(PeyChargeRequest request) {
            throw new AssertionError("B12 jamas emite un cobro");
        }

        @Override
        public PeyChargeLookupResult getCharge(String chargeId, PeyChargeMode mode) {
            lookups.add(chargeId);
            modes.add(mode);
            if (failure != null) {
                throw failure;
            }
            return results.getOrDefault(chargeId, new PeyChargeLookupResult.Inconclusive());
        }

        void found(String chargeId, PeyPayment... payments) {
            results.put(chargeId, new PeyChargeLookupResult.Found(
                    new PeyCharge(chargeId, chargeId, 0, null, null), List.of(payments)));
        }
    }

    record Event(String kind, UUID intentId, String reason) {
    }

    static final class RecordingEvents implements PaymentJobEvents {
        final List<Event> sent = new ArrayList<>();
        RuntimeException failure;

        @Override
        public void suspended(JobIntent intent, String reason) {
            record("suspended", intent, reason);
        }

        @Override
        public void failed(JobIntent intent, String reason) {
            record("failed", intent, reason);
        }

        private void record(String kind, JobIntent intent, String reason) {
            if (failure != null) {
                throw failure;
            }
            sent.add(new Event(kind, intent.id(), reason));
        }
    }

    static final class RecordingMonitor implements PaymentJobsMonitor {
        final Map<JobMetric, Long> counts = new EnumMap<>(JobMetric.class);
        final List<String> alerts = new ArrayList<>();
        Map<PaymentIntentStatus, StatusStat> lastSnapshot;

        @Override
        public void count(JobMetric metric, long amount) {
            counts.merge(metric, amount, Long::sum);
        }

        @Override
        public void snapshot(Map<PaymentIntentStatus, StatusStat> stats, Instant now) {
            lastSnapshot = Map.copyOf(stats);
        }

        @Override
        public void alert(JobAlert alert, long inStatus, Duration oldestAge) {
            alerts.add(alert + ":" + inStatus + ":" + oldestAge.toSeconds());
        }

        long count(JobMetric metric) {
            return counts.getOrDefault(metric, 0L);
        }
    }

    static final class FakeFormalCases implements FormalCases {
        int created;
        int calls;
        RuntimeException failure;

        @Override
        public int openMissing(int limit) {
            calls++;
            if (failure != null) {
                throw failure;
            }
            return created;
        }
    }

    /** Transaccion de mentira con rollback: si el trabajo lanza, el almacen vuelve a como estaba. */
    static final class RollbackAtomic implements Atomic {
        private final FakeStore store;

        RollbackAtomic(FakeStore store) {
            this.store = store;
        }

        @Override
        public <T> T run(Supplier<T> work) {
            Map<UUID, JobIntent> before = store.snapshot();
            try {
                return work.get();
            } catch (RuntimeException failure) {
                store.restore(before);
                throw failure;
            }
        }
    }
}
