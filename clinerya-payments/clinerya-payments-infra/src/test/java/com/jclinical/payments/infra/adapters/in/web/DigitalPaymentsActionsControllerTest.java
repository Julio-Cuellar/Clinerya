package com.jclinical.payments.infra.adapters.in.web;

import com.jclinical.core.payments.PaymentMessageLogPort;
import com.jclinical.payments.domain.digital.*;
import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import com.jclinical.payments.domain.tx.Atomic;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class DigitalPaymentsActionsControllerTest {
    private static final UUID CLINIC = UUID.randomUUID();
    private static final UUID INTENT = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-13T12:00:00Z");
    private MockMvc mvc;
    private MemoryActions store;
    private List<Object> events;

    @BeforeEach void setup() {
        store = new MemoryActions(); events = new ArrayList<>();
        var perms = new DigitalPaymentsPermissionPort() {
            @Override public boolean canView(UUID user, UUID clinic) { return USER.equals(user) && CLINIC.equals(clinic); }
            @Override public boolean canManage(UUID user, UUID clinic) { return USER.equals(user) && CLINIC.equals(clinic); }
        };
        DigitalPaymentsReadPort read = new DigitalPaymentsReadPort() {
            final DigitalPaymentRow row = new DigitalPaymentRow(INTENT, UUID.randomUUID(), UUID.randomUUID(), PaymentIntentStatus.ISSUED,
                    1, 12_550, "CODI", null, null, null, "DONE", NOW.minusSeconds(10), NOW, NOW.plusSeconds(3600));
            @Override public DigitalPaymentsPage list(UUID clinic, DigitalPaymentsFilter filter) { return new DigitalPaymentsPage(List.of(row), 1, 0, 20); }
            @Override public DigitalPaymentsSummary summary(UUID clinic) { return new DigitalPaymentsSummary(Map.of(),0,0,java.time.Duration.ZERO,0); }
            @Override public Optional<DigitalPaymentDetailData> detail(UUID clinic, UUID intent) { return Optional.of(new DigitalPaymentDetailData(row, null, List.of())); }
        };
        var query = new DigitalPaymentsQueryService(read, PaymentMessageLogPort.NONE, perms, Clock.fixed(NOW, ZoneOffset.UTC), store, 3, 2);
        var actionService = new DigitalPaymentActionsService((clinic, intent) -> Optional.of(new ResendFactsPort.ResendFacts(
                INTENT, CLINIC, UUID.randomUUID(), "ISSUED", 12_550, NOW.plusSeconds(3600), false)), store, perms,
                (key, event) -> events.add(event), Atomic.NONE, Clock.fixed(NOW, ZoneOffset.UTC), 3, 2);
        mvc = MockMvcBuilders.standaloneSetup(new DigitalPaymentsController(query, actionService, principal -> USER)).build();
    }

    @Test void acceptsAndDeduplicatesSameRequestAndProvidesActionStatus() throws Exception {
        String key = "safe_key-1";
        var first = mvc.perform(post(path()).header("Idempotency-Key", key).principal(() -> "staff")
                        .contentType("application/json").content("{\"confirmedAmountCents\":12550,\"note\":\"ok\"}"))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.status").value("REQUESTED"))
                .andReturn().getResponse().getContentAsString();
        String actionId = first.replaceAll(".*\\\"actionId\\\":\\\"([^\\\"]+)\\\".*", "$1");
        mvc.perform(post(path()).header("Idempotency-Key", key).principal(() -> "staff")
                        .contentType("application/json").content("{\"confirmedAmountCents\":12550,\"note\":\"ok\"}"))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.actionId").value(actionId));
        org.junit.jupiter.api.Assertions.assertEquals(1, events.size());
        mvc.perform(get(basePath() + "/actions/" + actionId).principal(() -> "staff"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.kind").value("RESEND_QR"));
    }

    @Test void mapsInvalidKeyAmountMismatchAndRateLimitWithRetryAfter() throws Exception {
        mvc.perform(post(path()).principal(() -> "staff").contentType("application/json")
                        .content("{\"confirmedAmountCents\":12550}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("INVALID_IDEMPOTENCY_KEY"));
        mvc.perform(post(path()).header("Idempotency-Key", "wrong-amount").principal(() -> "staff").contentType("application/json")
                        .content("{\"confirmedAmountCents\":1}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("AMOUNT_MISMATCH"));
        store.count = 3;
        mvc.perform(post(path()).header("Idempotency-Key", "rate-limited").principal(() -> "staff").contentType("application/json")
                        .content("{\"confirmedAmountCents\":12550}"))
                .andExpect(status().isTooManyRequests()).andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.reason").value("RESEND_RATE_LIMITED"));
    }

    private static String basePath() { return "/api/v1/clinics/" + CLINIC + "/payments/digital/" + INTENT; }
    private static String path() { return basePath() + "/actions/resend-qr"; }

    private static final class MemoryActions implements PaymentStaffActionStore {
        final Map<String, PaymentStaffAction> byKey = new HashMap<>(); int count;
        @Override public Optional<PaymentStaffAction> findByIdempotencyKey(UUID clinic, String key) { return Optional.ofNullable(byKey.get(key)); }
        @Override public Optional<PaymentStaffAction> findById(UUID clinic, UUID id) { return byKey.values().stream().filter(a -> a.clinicId().equals(clinic) && a.id().equals(id)).findFirst(); }
        @Override public InsertResult insertRequested(PaymentStaffAction action) { var old = byKey.get(action.idempotencyKey()); if (old != null) return new InsertResult(old,false); byKey.put(action.idempotencyKey(),action); count++; return new InsertResult(action,true); }
        @Override public int countByIntentSince(UUID clinic, UUID intent, PaymentStaffAction.Kind kind, Instant since) { return count; }
        @Override public int countByClinicSince(UUID clinic, PaymentStaffAction.Kind kind, Instant since) { return count; }
        @Override public Optional<Instant> lastRequestedAt(UUID clinic, UUID intent, PaymentStaffAction.Kind kind) { return Optional.empty(); }
        @Override public boolean markProcessed(UUID clinic, UUID id, PaymentStaffAction.Status status, String code, Instant at) { return false; }
    }
}
