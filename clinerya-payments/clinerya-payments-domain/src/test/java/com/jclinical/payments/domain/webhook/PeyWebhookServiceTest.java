package com.jclinical.payments.domain.webhook;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PeyWebhookServiceTest {

    private static final String SECRET = "whsec_MfKQ9r8GKYqrTwjUPD8ILPZIo2LaLaSw";
    private static final String ID = "msg_p5jXN8AQM9LWM0D4loKWxJek";
    private static final String TIMESTAMP = "1614265330";
    private static final byte[] BODY = "{\"test\": 2432232314}".getBytes(StandardCharsets.UTF_8);
    private static final String SIGNATURE = "v1,g0hM9SsE+OTPJTGt/tmIKtSyZlE3uFJELVlNIOLJ1OE=";
    private static final Clock CLOCK = Clock.fixed(Instant.ofEpochSecond(1614265330), ZoneOffset.UTC);

    private final RecordingInbox inbox = new RecordingInbox();
    private PeyWebhookFields parsed = new PeyWebhookFields("payment.completed", "01JEXYZ", "chg_1", 15000L);
    private final PeyWebhookService service = new PeyWebhookService(
            Optional.of(new StandardWebhookSignature(SECRET, 300)), body -> Optional.ofNullable(parsed), inbox, CLOCK);

    @Test
    void aValidNotificationIsStoredRawWithItsMinimalFields() {
        WebhookOutcome outcome = service.receive(ID, TIMESTAMP, SIGNATURE, BODY);

        assertEquals(WebhookOutcome.ACCEPTED, outcome);
        InboxEntry entry = inbox.entries.get(0);
        assertEquals(ID, entry.webhookId());
        assertEquals("{\"test\": 2432232314}", entry.rawBody());
        assertEquals("payment.completed", entry.eventType());
        assertEquals("01JEXYZ", entry.transactionId());
        assertEquals("chg_1", entry.chargeId());
        assertEquals(15000L, entry.paidAmountCents());
        assertEquals(Instant.ofEpochSecond(1614265330), entry.webhookTimestamp());
        assertTrue(entry.parsed());
    }

    @Test
    void theIntentRefAndPaidAtTravelToTheInboxSoB8CanLinkAndClassify() {
        java.util.UUID ref = java.util.UUID.fromString("7f3c9d10-2222-4444-8888-1234567890cd");
        parsed = new PeyWebhookFields("codi.qr.payment_received", "01JEXYZ", "chg_1", 15000L, ref,
                Instant.ofEpochSecond(1614265000));

        assertEquals(WebhookOutcome.ACCEPTED, service.receive(ID, TIMESTAMP, SIGNATURE, BODY));

        InboxEntry entry = inbox.entries.get(0);
        assertEquals(ref, entry.intentRef());
        assertEquals(Instant.ofEpochSecond(1614265000), entry.paidAt());
    }

    @Test
    void replaysAndDuplicateTransactionsAreAcknowledgedSoPeyStopsRetrying() {
        inbox.next = InboxResult.REPLAY;
        assertEquals(WebhookOutcome.ACCEPTED_REPLAY, service.receive(ID, TIMESTAMP, SIGNATURE, BODY));

        inbox.next = InboxResult.DUPLICATE_TRANSACTION;
        assertEquals(WebhookOutcome.ACCEPTED_DUPLICATE, service.receive(ID, TIMESTAMP, SIGNATURE, BODY));
    }

    @Test
    void aSignedBodyWithoutTheMinimalFieldsIsKeptForReview() {
        parsed = new PeyWebhookFields("payment.completed", null, null, null);

        assertEquals(WebhookOutcome.ACCEPTED_UNPARSEABLE, service.receive(ID, TIMESTAMP, SIGNATURE, BODY));
        assertEquals(false, inbox.entries.get(0).parsed());

        parsed = null;
        assertEquals(WebhookOutcome.ACCEPTED_UNPARSEABLE, service.receive(ID, TIMESTAMP, SIGNATURE, BODY));
    }

    @Test
    void nothingIsStoredUnlessTheSignatureIsValid() {
        assertEquals(WebhookOutcome.REJECTED_SIGNATURE, service.receive(ID, TIMESTAMP, "v1,AAAA", BODY));
        assertEquals(WebhookOutcome.REJECTED_STALE, service.receive(ID, "1614260000", SIGNATURE, BODY));
        assertEquals(WebhookOutcome.REJECTED_MISSING_HEADERS, service.receive(ID, null, SIGNATURE, BODY));
        assertEquals(WebhookOutcome.REJECTED_MISSING_HEADERS, service.receive(ID, TIMESTAMP, SIGNATURE, null));
        assertTrue(inbox.entries.isEmpty());
    }

    @Test
    void withoutAConfiguredSecretEveryNotificationIsRefused() {
        PeyWebhookService unconfigured = new PeyWebhookService(Optional.empty(), body -> Optional.of(parsed), inbox, CLOCK);

        assertEquals(WebhookOutcome.NOT_CONFIGURED, unconfigured.receive(ID, TIMESTAMP, SIGNATURE, BODY));
        assertTrue(inbox.entries.isEmpty());
    }

    private static final class RecordingInbox implements PeyWebhookInboxPort {
        final List<InboxEntry> entries = new ArrayList<>();
        InboxResult next = InboxResult.NEW;

        @Override
        public InboxResult store(InboxEntry entry) {
            entries.add(entry);
            return next;
        }
    }
}
