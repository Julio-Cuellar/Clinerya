package com.jclinical.payments.domain.testsupport;

import com.jclinical.payments.domain.fraud.FraudAssessmentPort;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort.FraudAssessmentCompleted;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort.FraudAssessmentRequested;
import com.jclinical.payments.domain.fraud.FraudReviewPort;
import com.jclinical.payments.domain.fraud.PostWebhookContext;
import com.jclinical.payments.domain.fraud.PostWebhookContextPort;
import com.jclinical.payments.domain.events.PaymentEventsPort;
import com.jclinical.payments.domain.events.SuspendedPayment;
import com.jclinical.payments.domain.intent.IntentSettlementPort;
import com.jclinical.payments.domain.intent.IntentSnapshot;
import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import com.jclinical.payments.domain.ledger.PaymentTransaction;
import com.jclinical.payments.domain.review.ConfirmedPayment;
import com.jclinical.payments.domain.review.PaymentOutboxPort;
import com.jclinical.payments.domain.webhook.IntentLinkPort;
import com.jclinical.payments.domain.webhook.PendingWebhook;
import com.jclinical.payments.domain.webhook.WebhookDispatchPort;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Mundo en memoria de B8/B9: intents, ledger y casos (de {@link InMemoryPaymentsStore}) más la bandeja, las
 * revisiones antifraude y el outbox. {@link #run} revierte TODO si el trabajo lanza, igual que la transacción
 * única de la base: es lo que permite probar «aborta a la mitad ⇒ nada persistido».
 */
public class WebhookWorld extends InMemoryPaymentsStore implements WebhookDispatchPort, IntentLinkPort,
        IntentSettlementPort, FraudReviewPort, PaymentEventsPort, PaymentOutboxPort, PostWebhookContextPort {

    public static final class Row {
        public final PendingWebhook webhook;
        public String status = "RECEIVED";
        public int attempts;
        public String lastError;
        public UUID intentId;

        Row(PendingWebhook webhook) {
            this.webhook = webhook;
        }

        Row copy() {
            Row c = new Row(webhook);
            c.status = status;
            c.attempts = attempts;
            c.lastError = lastError;
            c.intentId = intentId;
            return c;
        }
    }

    public final Map<String, Row> inbox = new LinkedHashMap<>();
    public final List<FraudAssessmentRequested> requested = new ArrayList<>();
    public final List<SuspendedPayment> suspended = new ArrayList<>();
    public final List<ConfirmedPayment> confirmed = new ArrayList<>();
    public final List<FraudAssessmentCompleted> reviews = new ArrayList<>();
    public Runnable beforeRequested = () -> { };
    public Runnable beforeMarkProcessed = () -> { };
    public Runnable beforeConfirmed = () -> { };
    public PostWebhookContext context = new PostWebhookContext(FraudAssessmentPort.Channel.QR,
            "d47fa2a6db32613347f906babf5a64373fce80dfb5e5741ab304c53822e46cd3",
            new FraudAssessmentPort.PostSignals(0, 1, 45_000L));

    public Row add(PendingWebhook webhook) {
        Row row = new Row(webhook);
        inbox.put(webhook.webhookId(), row);
        return row;
    }

    @Override
    public <T> T run(Supplier<T> work) {
        Map<String, Row> savedInbox = new LinkedHashMap<>();
        inbox.forEach((k, v) -> savedInbox.put(k, v.copy()));
        int r = requested.size();
        int s = suspended.size();
        int c = confirmed.size();
        int f = reviews.size();
        try {
            return super.run(work);
        } catch (RuntimeException ex) {
            inbox.clear();
            inbox.putAll(savedInbox);
            truncate(requested, r);
            truncate(suspended, s);
            truncate(confirmed, c);
            truncate(reviews, f);
            throw ex;
        }
    }

    private static void truncate(List<?> list, int size) {
        while (list.size() > size) {
            list.remove(list.size() - 1);
        }
    }

    // ---- WebhookDispatchPort ----
    @Override
    public Optional<PendingWebhook> claimNext(Set<String> excluded) {
        return inbox.values().stream()
                .filter(row -> row.status.equals("RECEIVED") && !excluded.contains(row.webhook.webhookId()))
                .map(row -> row.webhook).findFirst();
    }

    @Override
    public void markProcessed(String webhookId, UUID intentId, Instant at) {
        beforeMarkProcessed.run();
        Row row = inbox.get(webhookId);
        if (row == null || !row.status.equals("RECEIVED")) {
            throw new IllegalStateException("La fila de la bandeja ya no está RECEIVED");
        }
        row.status = "PROCESSED";
        row.intentId = intentId;
    }

    @Override
    public void recordFailure(String webhookId, String code, boolean permanent, int maxAttempts) {
        Row row = inbox.get(webhookId);
        if (row == null || !row.status.equals("RECEIVED")) {
            return;
        }
        row.attempts++;
        row.lastError = code;
        if (permanent || row.attempts >= maxAttempts) {
            row.status = "FAILED";
        }
    }

    // ---- IntentLinkPort ----
    @Override
    public Optional<UUID> findIdByChargeId(String chargeId) {
        return intents.values().stream().filter(i -> chargeId != null && chargeId.equals(i.chargeId()))
                .map(IntentSnapshot::id).findFirst();
    }

    @Override
    public boolean exists(UUID intentId) {
        return intents.containsKey(intentId);
    }

    @Override
    public boolean bindChargeId(UUID intentId, String chargeId) {
        IntentSnapshot current = intents.get(intentId);
        if (current == null || current.chargeId() != null || findIdByChargeId(chargeId).isPresent()) {
            return false;
        }
        intents.put(intentId, current.withChargeId(chargeId));
        return true;
    }

    // ---- IntentSettlementPort ----
    @Override
    public boolean markPaid(UUID intentId, PaymentTransaction primary) {
        IntentSnapshot current = intents.get(intentId);
        if (current == null || current.status() != PaymentIntentStatus.RISK_PENDING) {
            return false;
        }
        intents.put(intentId, current.withStatus(PaymentIntentStatus.PAID)
                .withPayment(primary.transactionId(), primary.amountCents(), primary.paidAt()));
        return true;
    }

    @Override
    public boolean markReviewRequired(UUID intentId, PaymentIntentStatus expected, String failureReason,
                                      PaymentTransaction primary) {
        IntentSnapshot current = intents.get(intentId);
        if (current == null || current.status() != expected) {
            return false;
        }
        IntentSnapshot next = current.withStatus(PaymentIntentStatus.REVIEW_REQUIRED).withFailureReason(failureReason);
        if (primary != null && current.paidAt() == null) {
            next = next.withPayment(primary.transactionId(), primary.amountCents(), primary.paidAt());
        }
        intents.put(intentId, next);
        return true;
    }

    // ---- FraudReviewPort ----
    @Override
    public boolean recordPostWebhook(FraudAssessmentCompleted completed) {
        boolean known = reviews.stream().anyMatch(r -> r.correlationEventId().equals(completed.correlationEventId()));
        if (known) {
            return false;
        }
        reviews.add(completed);
        return true;
    }

    // ---- PaymentEventsPort ----
    @Override
    public void enqueueFraudAssessmentRequested(FraudAssessmentRequested event) {
        beforeRequested.run();
        requested.add(event);
    }

    @Override
    public void enqueueSuspended(SuspendedPayment event) {
        suspended.add(event);
    }

    // ---- PaymentOutboxPort ----
    @Override
    public void enqueueConfirmed(ConfirmedPayment event) {
        beforeConfirmed.run();
        confirmed.add(event);
    }

    // ---- PostWebhookContextPort ----
    @Override
    public PostWebhookContext load(UUID intentId, String webhookId, Instant now) {
        return context;
    }
}
