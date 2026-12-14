package com.jclinical.payments.domain.webhook;

import com.jclinical.payments.domain.account.ClinicPeyCredentialsPort;
import com.jclinical.payments.domain.account.PeyCredentials;
import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PeyWebhookServiceTest {

    private static final String SECRET = "whsec_MfKQ9r8GKYqrTwjUPD8ILPZIo2LaLaSw";
    private static final String ID = "msg_p5jXN8AQM9LWM0D4loKWxJek";
    private static final String TIMESTAMP = "1614265330";
    private static final byte[] BODY = "{\"test\": 2432232314}".getBytes(StandardCharsets.UTF_8);
    private static final String SIGNATURE = "v1,g0hM9SsE+OTPJTGt/tmIKtSyZlE3uFJELVlNIOLJ1OE=";
    private static final Clock CLOCK = Clock.fixed(Instant.ofEpochSecond(1614265330), ZoneOffset.UTC);
    private static final UUID CLINIC_A = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final UUID CLINIC_B = UUID.fromString("20000000-0000-0000-0000-000000000002");
    private static final String KEY_A = "a".repeat(43);
    private static final String KEY_B = "b".repeat(43);
    private static final byte[] SECRET_A = "secreto-de-prueba-clinica-a".getBytes(StandardCharsets.UTF_8);
    private static final byte[] SECRET_B = "secreto-de-prueba-clinica-b".getBytes(StandardCharsets.UTF_8);

    private final RecordingInbox inbox = new RecordingInbox();
    private final RecordingCredentials credentials = new RecordingCredentials();
    private PeyWebhookFields parsed = new PeyWebhookFields("payment.completed", "01JEXYZ", "chg_1", 15000L);
    private final PeyWebhookService service = new PeyWebhookService(
            credentials, Optional.of(new StandardWebhookSignature(SECRET, 300)), 300,
            body -> Optional.ofNullable(parsed), inbox, CLOCK);

    @Test
    void aSignatureFromClinicACannotBeUsedAtClinicBsUrl() throws Exception {
        assertEquals(WebhookOutcome.REJECTED_SIGNATURE, service.receive(KEY_B, ID, TIMESTAMP, sign(SECRET_A), BODY));
        assertTrue(inbox.entries.isEmpty());
        assertTrue(credentials.verified.isEmpty());
    }

    @Test
    void anUnknownKeyAndAClinicWithoutASecretHaveDifferentOutcomes() throws Exception {
        credentials.byKey = Map.of(KEY_A, PeyCredentials.empty(CLINIC_A, KEY_A));

        assertEquals(WebhookOutcome.UNKNOWN_KEY, service.receive(KEY_B, ID, TIMESTAMP, sign(SECRET_A), BODY));
        assertEquals(WebhookOutcome.NOT_CONFIGURED, service.receive(KEY_A, ID, TIMESTAMP, sign(SECRET_A), BODY));
        assertTrue(inbox.entries.isEmpty());
        assertTrue(credentials.verified.isEmpty());
    }

    @Test
    void anAcceptedClinicWebhookStoresItsClinicAndRecordsTheVerificationTime() throws Exception {
        assertEquals(WebhookOutcome.ACCEPTED, service.receive(KEY_A, ID, TIMESTAMP, sign(SECRET_A), BODY));
        assertEquals(CLINIC_A, inbox.entries.getFirst().clinicId());
        assertEquals(Map.of(CLINIC_A, CLOCK.instant()), credentials.verified);
    }

    @Test
    void verificationWriteFailureDoesNotFailAnAcceptedWebhook() throws Exception {
        credentials.failVerification = true;

        assertEquals(WebhookOutcome.ACCEPTED, service.receive(KEY_B, ID, TIMESTAMP, sign(SECRET_B), BODY));
        assertEquals(CLINIC_B, inbox.entries.getFirst().clinicId());
    }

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
        assertNull(entry.clinicId());
        assertTrue(credentials.verified.isEmpty());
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
        PeyWebhookService unconfigured = new PeyWebhookService(
                credentials, Optional.empty(), 300, body -> Optional.of(parsed), inbox, CLOCK);

        assertEquals(WebhookOutcome.NOT_CONFIGURED, unconfigured.receive(ID, TIMESTAMP, SIGNATURE, BODY));
        assertTrue(inbox.entries.isEmpty());
    }

    private static String sign(byte[] secret) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret, "HmacSHA256"));
        mac.update((ID + "." + TIMESTAMP + ".").getBytes(StandardCharsets.UTF_8));
        return "v1," + Base64.getEncoder().encodeToString(mac.doFinal(BODY));
    }

    private static final class RecordingCredentials implements ClinicPeyCredentialsPort {
        Map<String, PeyCredentials> byKey = Map.of(
                KEY_A, withSecret(CLINIC_A, KEY_A, SECRET_A),
                KEY_B, withSecret(CLINIC_B, KEY_B, SECRET_B));
        Map<UUID, Instant> verified = new java.util.HashMap<>();
        boolean failVerification;

        private static PeyCredentials withSecret(UUID clinic, String key, byte[] secret) {
            return new PeyCredentials(clinic, null, "whsec_" + Base64.getEncoder().encodeToString(secret),
                    key, null, null);
        }

        @Override
        public Optional<PeyCredentials> findByWebhookKey(String webhookKey) {
            return Optional.ofNullable(byKey.get(webhookKey));
        }

        @Override
        public void markWebhookVerified(UUID clinicId, Instant at) {
            if (failVerification) {
                throw new IllegalStateException("Fallo simulado");
            }
            verified.putIfAbsent(clinicId, at);
        }

        @Override
        public Optional<PeyCredentials> findByClinic(UUID clinicId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void save(PeyCredentials credentials, UUID updatedBy) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void markConnectionVerified(UUID clinicId, Instant at) {
            throw new UnsupportedOperationException();
        }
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
