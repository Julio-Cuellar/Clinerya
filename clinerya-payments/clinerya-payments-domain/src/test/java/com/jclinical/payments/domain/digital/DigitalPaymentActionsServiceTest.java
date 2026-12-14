package com.jclinical.payments.domain.digital;

import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.core.events.PaymentQrResendRequestedEvent;
import com.jclinical.payments.domain.tx.Atomic;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class DigitalPaymentActionsServiceTest {
    private static final UUID USER = UUID.randomUUID();
    private static final UUID CLINIC = UUID.randomUUID();
    private static final UUID INTENT = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-13T12:00:00Z");

    @Test
    void retryWithSameKeyAndBodyReturnsSameActionAndPublishesOneEvent() {
        Fixture f = new Fixture();
        var first = f.service.requestResend(USER, CLINIC, INTENT, "stable-key", 12_550L, "aviso");
        PaymentStaffAction saved = f.store.byKey.get("stable-key");
        f.store.byKey.put("stable-key", new PaymentStaffAction(saved.id(), saved.clinicId(), saved.intentId(), saved.kind(),
                saved.idempotencyKey(), saved.requestHash(), saved.actorUserId(), saved.note(), saved.confirmedAmountCents(),
                saved.riskAcknowledged(), PaymentStaffAction.Status.COMPLETED, "ENQUEUED", saved.createdAt(), NOW));
        var retry = f.service.requestResend(USER, CLINIC, INTENT, "stable-key", 12_550L, "aviso");
        assertEquals(first.actionId(), retry.actionId());
        assertEquals("REQUESTED", retry.status());
        assertEquals(1, f.events.size());
        assertEquals(UUID.nameUUIDFromBytes(("resend:" + first.actionId()).getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                ((PaymentQrResendRequestedEvent) f.events.getFirst()).eventId());
    }

    @Test
    void rejectsExpiringQrAmountMismatchFourthRequestChangedFactsAndReusedKey() {
        Fixture expiring = new Fixture(); expiring.facts = facts("ISSUED", NOW.plusSeconds(90), false);
        assertReason("QR_EXPIRING", () -> expiring.service.requestResend(USER, CLINIC, INTENT, "k1", 12_550L, null));
        Fixture mismatch = new Fixture();
        assertReason("AMOUNT_MISMATCH", () -> mismatch.service.requestResend(USER, CLINIC, INTENT, "k1", 1L, null));
        Fixture limited = new Fixture(); limited.store.count = 3;
        assertReason("RESEND_RATE_LIMITED", () -> limited.service.requestResend(USER, CLINIC, INTENT, "k1", 12_550L, null));
        Fixture changed = new Fixture(); changed.facts = facts("CLOSED", NOW.plusSeconds(600), false);
        assertReason("INTENT_NOT_ISSUED", () -> changed.service.requestResend(USER, CLINIC, INTENT, "k1", 12_550L, null));
        Fixture reused = new Fixture(); reused.service.requestResend(USER, CLINIC, INTENT, "k1", 12_550L, "one");
        assertReason("IDEMPOTENCY_KEY_REUSED", () -> reused.service.requestResend(USER, CLINIC, INTENT, "k1", 12_550L, "two"));
    }

    @Test
    void actionStatusIsScopedToClinicAndIntent() {
        Fixture f = new Fixture();
        var requested = f.service.requestResend(USER, CLINIC, INTENT, "key", 12_550L, null);
        assertEquals(requested.actionId(), f.service.actionStatus(USER, CLINIC, INTENT, requested.actionId()).actionId());
        assertReason("NOT_FOUND", () -> f.service.actionStatus(USER, UUID.randomUUID(), INTENT, requested.actionId()));
    }

    @Test
    void actionErrorsExposeClosedReasonCategoryAndRetryDelay() {
        var basic = new DigitalPaymentActionException("INVALID_IDEMPOTENCY_KEY", DigitalPaymentActionException.Category.BAD_REQUEST);
        assertEquals("INVALID_IDEMPOTENCY_KEY", basic.reason());
        assertEquals(DigitalPaymentActionException.Category.BAD_REQUEST, basic.category());
        assertEquals(0, basic.retryAfterSeconds());
        var limited = new DigitalPaymentActionException("RESEND_RATE_LIMITED", DigitalPaymentActionException.Category.RATE_LIMITED, 120);
        assertEquals(120, limited.retryAfterSeconds());
    }

    private static void assertReason(String reason, org.junit.jupiter.api.function.Executable call) {
        var ex = assertThrows(DigitalPaymentActionException.class, call);
        assertEquals(reason, ex.reason());
    }
    private static ResendFactsPort.ResendFacts facts(String status, Instant expires, boolean paid) {
        return new ResendFactsPort.ResendFacts(INTENT, CLINIC, UUID.randomUUID(), status, 12_550L, expires, paid);
    }

    private static final class Fixture {
        ResendFactsPort.ResendFacts facts = facts("ISSUED", NOW.plusSeconds(3600), false);
        final MemoryStore store = new MemoryStore();
        final List<Object> events = new ArrayList<>();
        final DigitalPaymentActionsService service = new DigitalPaymentActionsService(
                (clinic, intent) -> Objects.equals(clinic, CLINIC) && Objects.equals(intent, INTENT) ? Optional.of(facts) : Optional.empty(),
                store, new DigitalPaymentsPermissionPort() {
                    @Override public boolean canView(UUID user, UUID clinic) { return true; }
                    @Override public boolean canManage(UUID user, UUID clinic) { return true; }
                }, (key, event) -> events.add(event), Atomic.NONE,
                Clock.fixed(NOW, ZoneOffset.UTC), 3, 2);
    }

    private static final class MemoryStore implements PaymentStaffActionStore {
        final Map<String, PaymentStaffAction> byKey = new HashMap<>();
        int count;
        @Override public Optional<PaymentStaffAction> findByIdempotencyKey(UUID clinic, String key) { return Optional.ofNullable(byKey.get(key)); }
        @Override public Optional<PaymentStaffAction> findById(UUID clinic, UUID id) { return byKey.values().stream().filter(a -> a.id().equals(id) && a.clinicId().equals(clinic)).findFirst(); }
        @Override public InsertResult insertRequested(PaymentStaffAction action) {
            var old = byKey.get(action.idempotencyKey());
            if (old != null) return new InsertResult(old, false);
            byKey.put(action.idempotencyKey(), action); count++;
            return new InsertResult(action, true);
        }
        @Override public int countByIntentSince(UUID clinic, UUID intent, PaymentStaffAction.Kind kind, Instant since) { return count; }
        @Override public int countByClinicSince(UUID clinic, PaymentStaffAction.Kind kind, Instant since) { return count; }
        @Override public Optional<Instant> lastRequestedAt(UUID clinic, UUID intent, PaymentStaffAction.Kind kind) { return Optional.empty(); }
        @Override public boolean markProcessed(UUID clinic, UUID id, PaymentStaffAction.Status status, String code, Instant at) { return false; }
    }
}
