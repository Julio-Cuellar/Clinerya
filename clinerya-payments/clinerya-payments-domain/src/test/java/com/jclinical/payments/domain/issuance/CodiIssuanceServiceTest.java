package com.jclinical.payments.domain.issuance;

import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.core.events.PaymentCodiFailedEvent;
import com.jclinical.core.events.PaymentCodiIssuedEvent;
import com.jclinical.core.events.PaymentCodiSuspendedEvent;
import com.jclinical.core.events.PaymentRetryRejectedEvent;
import com.jclinical.payments.domain.account.ClinicPeyAccount;
import com.jclinical.payments.domain.account.ClinicPeyAccountPort;
import com.jclinical.payments.domain.account.PeyAccountNotConfiguredException;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort.Decision;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort.PreQrRequest;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort.PreQrResponse;
import com.jclinical.payments.domain.fraud.FraudAssessmentPort.PreQrSignals;
import com.jclinical.payments.domain.fraud.FraudContractIds;
import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import com.jclinical.payments.domain.pey.PeyCharge;
import com.jclinical.payments.domain.pey.PeyChargeLookupResult;
import com.jclinical.payments.domain.pey.PeyChargeMode;
import com.jclinical.payments.domain.pey.PeyChargeRequest;
import com.jclinical.payments.domain.pey.PeyChargeResult;
import com.jclinical.payments.domain.pey.PeyClient;
import com.jclinical.payments.domain.pey.PeyClientProvider;
import com.jclinical.payments.domain.policy.DepositLimits;
import com.jclinical.payments.domain.policy.DepositPolicy;
import com.jclinical.payments.domain.policy.DepositPolicyPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * B6/B6b (plan v4.19 §3, §4, §6.1, I12, N-22…N-24, E4, E5, F-02, F-03): flujo de emision con dobles de Pey, Agenda,
 * antifraude y base en memoria. Sin red, sin Pey real.
 */
class CodiIssuanceServiceTest {
    private static final byte[] QR_PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3};


    private static final Instant NOW = Instant.parse("2026-12-14T16:00:00Z");
    private static final Instant VALID_UNTIL = NOW.plus(Duration.ofMinutes(30));
    private static final UUID CLINIC = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final UUID REQUEST = UUID.fromString("30000000-0000-0000-0000-000000000001");
    private static final UUID HOLD = UUID.fromString("60000000-0000-0000-0000-000000000001");
    private static final UUID DOCTOR = UUID.fromString("70000000-0000-0000-0000-000000000001");
    private static final UUID PATIENT = UUID.fromString("80000000-0000-0000-0000-000000000001");
    private static final UUID EVENT_ID = UUID.fromString("a0000000-0000-0000-0000-000000000001");
    private static final long DEPOSIT = 15_000L;

    private final InMemoryIssuanceStore store = new InMemoryIssuanceStore();
    private final List<Published> published = new ArrayList<>();
    private final List<String> calls = new ArrayList<>();
    private final List<Integer> txDepthAtExternalCall = new ArrayList<>();

    private final MutableClock clock = new MutableClock(NOW);
    private ClinicPeyAccount account = new ClinicPeyAccount(CLINIC, "01ACCOUNTULID", UUID.randomUUID(), true);
    private DepositPolicy policy = DepositPolicy.fixed(CLINIC, true, DEPOSIT, Duration.ofSeconds(900));
    private PayerContact payer = new PayerContact(PATIENT, "5512345678");
    private IssuanceSettings settings = new IssuanceSettings(PeyChargeMode.QR, 2, Duration.ofMinutes(10),
            new DepositLimits(100_000_000L, Duration.ofSeconds(3600)), "Anticipo de cita");

    private Decision fraudDecision = Decision.ALLOW;
    private RuntimeException fraudFailure;
    private final List<PreQrRequest> preQrRequests = new ArrayList<>();
    private HoldRenewalPort.HoldRenewal renewal;
    private RuntimeException renewFailure;
    private final List<Instant> renewRequests = new ArrayList<>();
    private boolean apiKeyConfigured = true;
    private PeyChargeResult peyResult;
    private RuntimeException peyFailure;
    private final List<PeyChargeRequest> peyRequests = new ArrayList<>();

    private CodiIssuanceService service;

    record Published(String routingKey, Object payload) { }

    @BeforeEach
    void setUp() {
        store.snapshotters.add(() -> {
            int size = published.size();
            return () -> {
                while (published.size() > size) {
                    published.remove(published.size() - 1);
                }
            };
        });
        renewal = new HoldRenewalPort.HoldRenewal.Renewed(NOW.plus(Duration.ofMinutes(30)));
        peyResult = new PeyChargeResult.Accepted(new PeyCharge("ref", "IDC-1", DEPOSIT,
                NOW.plusSeconds(900), "00020101021226QR", QR_PNG));
        service = build();
    }

    private CodiIssuanceService build() {
        DomainEventPublisherPort events = (routingKey, payload) -> published.add(new Published(routingKey, payload));
        ClinicPeyAccountPort accounts = new ClinicPeyAccountPort() {
            @Override
            public Optional<ClinicPeyAccount> findByClinic(UUID clinicId) {
                return Optional.ofNullable(account);
            }

            @Override
            public void save(ClinicPeyAccount toSave) {
                throw new UnsupportedOperationException();
            }
        };
        DepositPolicyPort policies = new DepositPolicyPort() {
            @Override
            public Optional<DepositPolicy> findByClinic(UUID clinicId) {
                return Optional.ofNullable(policy);
            }

            @Override
            public void save(DepositPolicy toSave) {
                throw new UnsupportedOperationException();
            }
        };
        PayerContactPort contacts = (clinicId, requestId) -> Optional.ofNullable(payer);
        PatientPseudonymizer pseudonymizer = new PatientPseudonymizer() {
            @Override
            public String pseudonym(UUID clinicId, UUID patientId) {
                return "a".repeat(64);
            }

            @Override
            public String keyId() {
                return "v1";
            }
        };
        FraudAssessmentPort fraud = request -> {
            if (fraudFailure != null) {
                throw fraudFailure;
            }
            preQrRequests.add(request);
            calls.add("fraud");
            return new PreQrResponse("1.0", UUID.randomUUID(), request.requestId(), request.paymentIntentId(), "PRE_QR",
                    fraudDecision, 10, "v1.0.0", List.of(), NOW.atOffset(ZoneOffset.UTC));
        };
        PreQrSignalsPort signals = (clinicId, patientHmac, intentId, now) -> new PreQrSignals(0, 0, 0, 0, 0, true);
        HoldRenewalPort holds = (clinicId, holdId, requestedExpiresAt) -> {
            txDepthAtExternalCall.add(store.depth);
            calls.add("renew");
            renewRequests.add(requestedExpiresAt);
            if (renewFailure != null) {
                throw renewFailure;
            }
            return renewal;
        };
        PeyClient pey = new PeyClient() {
            @Override
            public PeyChargeResult createCharge(PeyChargeRequest request) {
                txDepthAtExternalCall.add(store.depth);
                calls.add("pey");
                peyRequests.add(request);
                if (peyFailure != null) {
                    throw peyFailure;
                }
                return peyResult;
            }

            @Override
            public PeyChargeLookupResult getCharge(String chargeId, PeyChargeMode mode) {
                throw new UnsupportedOperationException("B6 nunca consulta Pey");
            }
        };
        PeyClientProvider clients = new PeyClientProvider() {
            @Override
            public PeyClient forClinic(UUID clinicId) {
                assertEquals(CLINIC, clinicId);
                if (!apiKeyConfigured) {
                    throw new PeyAccountNotConfiguredException(clinicId);
                }
                return pey;
            }

            @Override
            public void invalidate(UUID clinicId) {
                throw new UnsupportedOperationException();
            }
        };
        return new CodiIssuanceService(store, contacts, pseudonymizer, accounts, policies, fraud, signals, holds,
                clients, events, store, settings, clock);
    }

    private IssuanceCommand resolved() {
        return IssuanceCommand.requestResolved(EVENT_ID, CLINIC, REQUEST, HOLD, DOCTOR, DEPOSIT, VALID_UNTIL);
    }

    private UUID derivedIntent() {
        return PaymentEventIds.intentIdFor(EVENT_ID);
    }

    @SuppressWarnings("unchecked")
    private <T> List<T> events(String routingKey, Class<T> type) {
        return published.stream().filter(p -> p.routingKey().equals(routingKey)).map(p -> (T) p.payload()).toList();
    }

    // ---- camino feliz ----

    @Test
    void happyPathCreatesAnIntentIssuesTheQrAndPublishesIssued() {
        IssuanceReport report = service.handle(resolved());

        assertEquals(IssuanceOutcomes.CREATED, report.outcome());
        assertFalse(report.replay());
        assertEquals(PaymentIntentStatus.ISSUED, report.intentStatus());
        UUID intentId = derivedIntent();
        InMemoryIssuanceStore.Row row = store.row(intentId);
        assertEquals(PaymentIntentStatus.ISSUED, row.status);
        assertEquals("IDC-1", row.chargeId);
        assertEquals(NOW.plusSeconds(900), row.expiresAt);
        assertEquals("00020101021226QR", row.qrPayload);
        assertArrayEquals(QR_PNG, row.qrImage);
        assertEquals(PATIENT, row.patientId);
        assertEquals(EVENT_ID, row.sourceEventId);
        assertEquals(1, row.intent.attemptNumber());
        assertEquals(DEPOSIT, row.intent.amountCents());
        assertEquals(PeyChargeMode.QR, row.intent.channel());
        assertEquals("v1", row.intent.patientHmacKid());
        assertEquals(IssuanceOutcomes.CREATED, store.commands.get(EVENT_ID).outcome());
        assertEquals(List.of("fraud", "renew", "pey"), calls);

        PaymentCodiIssuedEvent issued = events(DomainEventRoutingKeys.PAYMENT_CODI_ISSUED, PaymentCodiIssuedEvent.class).get(0);
        assertEquals(intentId, issued.intentId());
        assertEquals(REQUEST, issued.requestId());
        assertEquals(CLINIC, issued.clinicId());
        assertEquals(1, issued.attemptNumber());
        assertEquals(NOW.plusSeconds(900), issued.expiresAt());
        assertEquals(PaymentEventIds.eventId(intentId, "issued"), issued.eventId());
        assertEquals(1, published.size());
    }

    @Test
    void thePeyRequestCarriesTheExactDepositTheQrChannelTheAccountAndNoPersonalData() {
        service.handle(resolved());

        PeyChargeRequest sent = peyRequests.get(0);
        assertEquals(DEPOSIT, sent.amountCents());
        assertEquals(PeyChargeMode.QR, sent.mode());
        assertEquals(derivedIntent(), sent.intentId());
        assertEquals("01ACCOUNTULID", sent.bankAccountId());
        assertEquals("Anticipo de cita", sent.concept());
        assertTrue(sent.concept().length() <= 40);
        assertNull(sent.phoneNumber());
        assertEquals(900, sent.expirationSeconds());
    }

    @Test
    void theCallsToAgendaAndPeyHappenOutsideAnyTransactionAndTheIntentIsIssuingBeforeThem() {
        service.handle(resolved());

        assertEquals(List.of(0, 0), txDepthAtExternalCall);
    }

    @Test
    void theHoldIsRenewedUntilTheQrTtlPlusTheMargin() {
        service.handle(resolved());

        assertEquals(List.of(NOW.plusSeconds(900).plus(Duration.ofMinutes(10))), renewRequests);
    }

    @Test
    void preQrIsAskedWithTheDeterministicRequestIdAndTheContractFields() {
        service.handle(resolved());

        PreQrRequest request = preQrRequests.get(0);
        assertEquals(FraudContractIds.preQrRequestId(derivedIntent()), request.requestId());
        assertEquals(derivedIntent(), request.paymentIntentId());
        assertEquals(CLINIC, request.clinicId());
        assertEquals(FraudAssessmentPort.Channel.QR, request.channel());
        assertEquals(DEPOSIT, request.amountCents());
        assertEquals(DEPOSIT, request.expectedAmountCents());
        assertEquals(1, request.attemptNumber());
        assertEquals(2, request.maxReissues());
        assertEquals("a".repeat(64), request.patientHmac());
        assertEquals(1, store.reviews.size());
    }

    // ---- ttl ----

    @Test
    void theQrTtlIsRaisedToTheMinimumOf360Seconds() {
        policy = DepositPolicy.fixed(CLINIC, true, DEPOSIT, Duration.ofSeconds(60));

        service.handle(resolved());

        assertEquals(360, peyRequests.get(0).expirationSeconds());
    }

    @Test
    void theQrTtlIsCappedAtTheConfiguredPeyMaximum() {
        policy = DepositPolicy.fixed(CLINIC, true, DEPOSIT, Duration.ofSeconds(7200));
        renewal = new HoldRenewalPort.HoldRenewal.Renewed(NOW.plus(Duration.ofHours(3)));

        service.handle(resolved());

        assertEquals(3600, peyRequests.get(0).expirationSeconds());
    }

    @Test
    void theQrTtlNeverExceedsTheRenewedHold() {
        renewal = new HoldRenewalPort.HoldRenewal.Renewed(NOW.plusSeconds(500));

        service.handle(resolved());

        assertEquals(500, peyRequests.get(0).expirationSeconds());
    }

    @Test
    void aRenewedHoldShorterThanThePeyMinimumFailsWithoutCallingPey() {
        renewal = new HoldRenewalPort.HoldRenewal.Renewed(NOW.plusSeconds(359));

        IssuanceReport report = service.handle(resolved());

        assertEquals(PaymentIntentStatus.ISSUE_FAILED, report.intentStatus());
        assertEquals("HOLD_TOO_SHORT", store.row(derivedIntent()).failureReason);
        assertTrue(peyRequests.isEmpty());
        assertEquals(1, events(DomainEventRoutingKeys.PAYMENT_CODI_FAILED, PaymentCodiFailedEvent.class).size());
    }

    // ---- caducidad (N-22, N-23, N-24) ----

    @Test
    void anExpiredRequestResolvedCreatesNoIntentNeverCallsAnyoneAndPublishesFailedRequestExpired() {
        clock.set(VALID_UNTIL.plusMillis(1));

        IssuanceReport report = service.handle(resolved());

        assertEquals(IssuanceOutcomes.REJECTED_EXPIRED, report.outcome());
        assertTrue(store.intents.isEmpty());
        assertTrue(calls.isEmpty());
        assertEquals(IssuanceOutcomes.REJECTED_EXPIRED, store.commands.get(EVENT_ID).outcome());
        PaymentCodiFailedEvent failed = events(DomainEventRoutingKeys.PAYMENT_CODI_FAILED, PaymentCodiFailedEvent.class).get(0);
        assertEquals(PaymentCodiFailedEvent.REQUEST_EXPIRED, failed.reason());
        assertEquals(1, failed.attemptNumber());
        assertEquals(PaymentEventIds.intentIdFor(EVENT_ID), failed.intentId());
        assertEquals(PaymentEventIds.eventId(EVENT_ID, "failed"), failed.eventId());
        assertEquals(REQUEST, failed.requestId());
        assertEquals(CLINIC, failed.clinicId());
    }

    @Test
    void theReplayOfAnExpiredEventReturnsTheSameOutcomeAndReemitsTheSameFailedWithoutAnIntent() {
        clock.set(VALID_UNTIL.plusSeconds(5));
        service.handle(resolved());

        clock.set(VALID_UNTIL.plusSeconds(60));
        IssuanceReport replay = service.handle(resolved());

        assertEquals(IssuanceOutcomes.REJECTED_EXPIRED, replay.outcome());
        assertTrue(replay.replay());
        assertTrue(store.intents.isEmpty());
        List<PaymentCodiFailedEvent> failed = events(DomainEventRoutingKeys.PAYMENT_CODI_FAILED, PaymentCodiFailedEvent.class);
        assertEquals(2, failed.size());
        assertEquals(failed.get(0).eventId(), failed.get(1).eventId());
        assertEquals(failed.get(0).intentId(), failed.get(1).intentId());
        assertTrue(calls.isEmpty());
    }

    @Test
    void anEventExactlyAtValidUntilPassesTheEarlyCheckButRenewHoldRejectsItWithHoldExpired() {
        clock.set(VALID_UNTIL);
        renewal = new HoldRenewalPort.HoldRenewal.Rejected("vencido");

        IssuanceReport report = service.handle(resolved());

        assertEquals(PaymentIntentStatus.ISSUE_FAILED, report.intentStatus());
        assertEquals("HOLD_EXPIRED", store.row(derivedIntent()).failureReason);
        assertEquals(List.of("fraud", "renew"), calls);
        PaymentCodiFailedEvent failed = events(DomainEventRoutingKeys.PAYMENT_CODI_FAILED, PaymentCodiFailedEvent.class).get(0);
        assertEquals("HOLD_EXPIRED", failed.reason());
    }

    @Test
    void theReplayOfTheFrontierCaseCreatesNoSecondIntentAndNoSecondEffect() {
        clock.set(VALID_UNTIL);
        renewal = new HoldRenewalPort.HoldRenewal.Rejected("vencido");
        service.handle(resolved());
        int publishedBefore = published.size();
        int callsBefore = calls.size();

        IssuanceReport replay = service.handle(resolved());

        assertTrue(replay.replay());
        assertEquals(1, store.intents.size());
        assertEquals(publishedBefore, published.size());
        assertEquals(callsBefore, calls.size());
    }

    @Test
    void aRejectedHoldBeforeValidUntilIsHoldUnavailable() {
        renewal = new HoldRenewalPort.HoldRenewal.Rejected("ocupado");

        service.handle(resolved());

        assertEquals("HOLD_UNAVAILABLE", store.row(derivedIntent()).failureReason);
        assertTrue(peyRequests.isEmpty());
    }

    @Test
    void aTechnicalFailureRenewingTheHoldFailsTheIntentWithoutCallingPey() {
        renewFailure = new IllegalStateException("agenda caida");

        IssuanceReport report = service.handle(resolved());

        assertEquals(PaymentIntentStatus.ISSUE_FAILED, report.intentStatus());
        assertEquals("HOLD_RENEWAL_ERROR", store.row(derivedIntent()).failureReason);
        assertTrue(peyRequests.isEmpty());
    }

    // ---- idempotencia (E5) ----

    @Test
    void aReplayOfAProcessedEventIsANoOpWithoutEffectsNorCalls() {
        service.handle(resolved());
        int publishedBefore = published.size();
        int callsBefore = calls.size();

        IssuanceReport replay = service.handle(resolved());

        assertTrue(replay.replay());
        assertEquals(IssuanceOutcomes.CREATED, replay.outcome());
        assertEquals(1, store.intents.size());
        assertEquals(publishedBefore, published.size());
        assertEquals(callsBefore, calls.size());
        assertEquals(1, peyRequests.size());
    }

    @Test
    void aReplayWhileTheIntentIsStillAssessingResumesTheFlowOnce() {
        // Estado: intent creado y comando resuelto, pero el proceso murio antes de PRE_QR.
        store.claimCommand(EVENT_ID, REQUEST);
        store.createIntent(intentOf(PaymentIntentStatus.ASSESSING), PATIENT, EVENT_ID);
        store.resolveCommand(EVENT_ID, IssuanceOutcomes.CREATED, null);

        IssuanceReport replay = service.handle(resolved());

        assertTrue(replay.replay());
        assertEquals(PaymentIntentStatus.ISSUED, store.statusOf(derivedIntent()));
        assertEquals(1, peyRequests.size());
    }

    @Test
    void aReplayWhileTheIntentIsIssuingNeverReissuesToPey() {
        store.claimCommand(EVENT_ID, REQUEST);
        store.createIntent(intentOf(PaymentIntentStatus.ASSESSING), PATIENT, EVENT_ID);
        store.casStatus(derivedIntent(), PaymentIntentStatus.ASSESSING, PaymentIntentStatus.ISSUING, null);
        store.resolveCommand(EVENT_ID, IssuanceOutcomes.CREATED, null);

        service.handle(resolved());

        assertTrue(peyRequests.isEmpty());
        assertEquals(PaymentIntentStatus.ISSUING, store.statusOf(derivedIntent()));
    }

    private IssuanceIntent intentOf(PaymentIntentStatus status) {
        return new IssuanceIntent(derivedIntent(), CLINIC, DOCTOR, REQUEST, HOLD, 1, DEPOSIT, PeyChargeMode.QR, 2,
                "a".repeat(64), "v1", status);
    }

    // ---- antifraude ----

    @Test
    void preQrBlockFailsTheIntentPublishesFailedAndNeverRenewsNorCallsPey() {
        fraudDecision = Decision.BLOCK;

        IssuanceReport report = service.handle(resolved());

        assertEquals(PaymentIntentStatus.ISSUE_FAILED, report.intentStatus());
        assertEquals("RISK_BLOCKED", store.row(derivedIntent()).failureReason);
        assertEquals(List.of("fraud"), calls);
        PaymentCodiFailedEvent failed = events(DomainEventRoutingKeys.PAYMENT_CODI_FAILED, PaymentCodiFailedEvent.class).get(0);
        assertEquals("RISK_BLOCKED", failed.reason());
        assertEquals(derivedIntent(), failed.intentId());
        assertEquals(1, store.reviews.size());
    }

    @Test
    void preQrReviewFailsTheIntentWithRiskReview() {
        fraudDecision = Decision.REVIEW;

        service.handle(resolved());

        assertEquals("RISK_REVIEW", store.row(derivedIntent()).failureReason);
        assertEquals(List.of("fraud"), calls);
    }

    @Test
    void anAntifraudExceptionFailsClosed() {
        fraudFailure = new IllegalStateException("sin respuesta");

        IssuanceReport report = service.handle(resolved());

        assertEquals(PaymentIntentStatus.ISSUE_FAILED, report.intentStatus());
        assertEquals("ANTIFRAUD_ERROR", store.row(derivedIntent()).failureReason);
        assertTrue(calls.isEmpty());
        assertEquals(1, events(DomainEventRoutingKeys.PAYMENT_CODI_FAILED, PaymentCodiFailedEvent.class).size());
    }

    // ---- configuracion local ----

    @Test
    void aMissingOrInactiveAccountFailsBeforeAskingTheAntifraud() {
        account = new ClinicPeyAccount(CLINIC, "01ACCOUNTULID", UUID.randomUUID(), false);

        service.handle(resolved());

        assertEquals("PEY_ACCOUNT_NOT_CONFIGURED", store.row(derivedIntent()).failureReason);
        assertTrue(calls.isEmpty());
    }

    @Test
    void anActiveAccountWithoutAnApiKeyFailsBeforeFraudAgendaOrPey() {
        apiKeyConfigured = false;

        IssuanceReport report = service.handle(resolved());

        assertEquals(PaymentIntentStatus.ISSUE_FAILED, report.intentStatus());
        assertEquals(PaymentIntentStatus.ISSUE_FAILED, store.statusOf(derivedIntent()));
        assertEquals(IssuanceReasons.PEY_ACCOUNT_NOT_CONFIGURED, store.row(derivedIntent()).failureReason);
        assertTrue(calls.isEmpty());
        assertTrue(store.reviews.isEmpty());
        assertEquals(1, published.size());
        assertEquals(IssuanceReasons.PEY_ACCOUNT_NOT_CONFIGURED,
                events(DomainEventRoutingKeys.PAYMENT_CODI_FAILED, PaymentCodiFailedEvent.class).getFirst().reason());
    }

    @Test
    void aMissingPolicyFailsClosed() {
        policy = null;

        service.handle(resolved());

        assertEquals("DEPOSIT_POLICY_MISSING", store.row(derivedIntent()).failureReason);
        assertTrue(calls.isEmpty());
    }

    @Test
    void anAmountOverTheCodiLimitFailsWithoutCallingAnyone() {
        settings = new IssuanceSettings(PeyChargeMode.QR, 2, Duration.ofMinutes(10),
                new DepositLimits(DEPOSIT - 1, Duration.ofSeconds(3600)), "Anticipo de cita");
        service = build();

        service.handle(resolved());

        assertEquals("AMOUNT_EXCEEDS_LIMIT", store.row(derivedIntent()).failureReason);
        assertTrue(calls.isEmpty());
    }

    // ---- Pey ----

    @Test
    void aDefinitiveRejectionFromPeyFailsTheIntentAndPublishesFailed() {
        peyResult = new PeyChargeResult.Rejected("PEY_BAD_REQUEST");

        IssuanceReport report = service.handle(resolved());

        assertEquals(PaymentIntentStatus.ISSUE_FAILED, report.intentStatus());
        assertEquals("PEY_BAD_REQUEST", store.row(derivedIntent()).failureReason);
        assertEquals("PEY_BAD_REQUEST",
                events(DomainEventRoutingKeys.PAYMENT_CODI_FAILED, PaymentCodiFailedEvent.class).get(0).reason());
        assertTrue(events(DomainEventRoutingKeys.PAYMENT_CODI_ISSUED, PaymentCodiIssuedEvent.class).isEmpty());
    }

    @Test
    void anUnsafeRejectionCodeIsNormalized() {
        peyResult = new PeyChargeResult.Rejected("texto libre con datos");

        service.handle(resolved());

        assertEquals("PEY_REJECTED", store.row(derivedIntent()).failureReason);
    }

    @Test
    void anAmbiguousPeyResultLeavesTheIntentUnknownAndPublishesSuspendedWithoutRetrying() {
        peyResult = new PeyChargeResult.Unknown();

        IssuanceReport report = service.handle(resolved());

        assertEquals(PaymentIntentStatus.UNKNOWN, report.intentStatus());
        assertEquals(1, peyRequests.size());
        PaymentCodiSuspendedEvent suspended =
                events(DomainEventRoutingKeys.PAYMENT_CODI_SUSPENDED, PaymentCodiSuspendedEvent.class).get(0);
        assertEquals("PEY_UNKNOWN", suspended.reason());
        assertEquals(derivedIntent(), suspended.intentId());
        assertEquals(1, suspended.attemptNumber());
        assertTrue(events(DomainEventRoutingKeys.PAYMENT_CODI_FAILED, PaymentCodiFailedEvent.class).isEmpty());
        // un replay del evento jamas reemite a Pey
        service.handle(resolved());
        assertEquals(1, peyRequests.size());
    }

    @Test
    void anExceptionFromTheClientIsTreatedAsUnknownAndNeverRetried() {
        peyFailure = new IllegalStateException("conexion perdida");

        IssuanceReport report = service.handle(resolved());

        assertEquals(PaymentIntentStatus.UNKNOWN, report.intentStatus());
        assertEquals(1, peyRequests.size());
    }

    @Test
    void aChargeThatOutlivesTheRenewedHoldCancelsTheIntentKeepsTheChargeAndPublishesSuspended() {
        renewal = new HoldRenewalPort.HoldRenewal.Renewed(NOW.plusSeconds(1000));
        peyResult = new PeyChargeResult.Accepted(new PeyCharge("ref", "IDC-2", DEPOSIT, NOW.plusSeconds(1001), "qr"));

        IssuanceReport report = service.handle(resolved());

        assertEquals(PaymentIntentStatus.CANCELLED, report.intentStatus());
        InMemoryIssuanceStore.Row row = store.row(derivedIntent());
        assertEquals("IDC-2", row.chargeId);
        assertEquals("CHARGE_EXCEEDS_HOLD", row.failureReason);
        assertEquals("CHARGE_EXCEEDS_HOLD",
                events(DomainEventRoutingKeys.PAYMENT_CODI_SUSPENDED, PaymentCodiSuspendedEvent.class).get(0).reason());
        assertTrue(events(DomainEventRoutingKeys.PAYMENT_CODI_ISSUED, PaymentCodiIssuedEvent.class).isEmpty());
        assertTrue(events(DomainEventRoutingKeys.PAYMENT_CODI_FAILED, PaymentCodiFailedEvent.class).isEmpty());
    }

    @Test
    void ifTheIssuingCasIsLostTheChargeIsPersistedOnTheUnknownIntentAndNothingIsPublished() {
        store.stealIssuingTo = PaymentIntentStatus.UNKNOWN;

        IssuanceReport report = service.handle(resolved());

        assertEquals(PaymentIntentStatus.UNKNOWN, report.intentStatus());
        InMemoryIssuanceStore.Row row = store.row(derivedIntent());
        assertEquals("IDC-1", row.chargeId);
        assertEquals("00020101021226QR", row.qrPayload);
        assertTrue(published.isEmpty());
    }

    @Test
    void theChargeRequestForPushCarriesThePhoneAndAFailureWithoutPhoneNeverCallsPey() {
        settings = new IssuanceSettings(PeyChargeMode.PUSH, 2, Duration.ofMinutes(10),
                new DepositLimits(100_000_000L, Duration.ofSeconds(3600)), "Anticipo de cita");
        service = build();

        service.handle(resolved());

        assertEquals(PeyChargeMode.PUSH, peyRequests.get(0).mode());
        assertEquals("5512345678", peyRequests.get(0).phoneNumber());
        assertEquals(FraudAssessmentPort.Channel.PUSH, preQrRequests.get(0).channel());
    }

    @Test
    void pushWithoutAPhoneFailsTheIntentWithoutCallingPey() {
        settings = new IssuanceSettings(PeyChargeMode.PUSH, 2, Duration.ofMinutes(10),
                new DepositLimits(100_000_000L, Duration.ofSeconds(3600)), "Anticipo de cita");
        service = build();
        payer = new PayerContact(PATIENT, null);

        service.handle(resolved());

        assertEquals("PUSH_PHONE_MISSING", store.row(derivedIntent()).failureReason);
        assertTrue(peyRequests.isEmpty());
    }

    // ---- datos faltantes y concurrencia ----

    @Test
    void ifTheRequestHasNoPatientNothingIsPersistedAndTheErrorPropagatesForTheListenerToRetry() {
        payer = null;

        assertThrows(IllegalStateException.class, () -> service.handle(resolved()));

        assertTrue(store.commands.isEmpty());
        assertTrue(store.intents.isEmpty());
        assertTrue(published.isEmpty());
    }

    @Test
    void aLiveIntentForTheSameRequestFromAnotherEventCreatesNothingAndPublishesNothing() {
        service.handle(resolved());
        UUID otherEvent = UUID.fromString("a0000000-0000-0000-0000-000000000002");
        int publishedBefore = published.size();

        IssuanceReport report = service.handle(
                IssuanceCommand.requestResolved(otherEvent, CLINIC, REQUEST, HOLD, DOCTOR, DEPOSIT, VALID_UNTIL));

        assertEquals(IssuanceOutcomes.REJECTED_LIVE_INTENT, report.outcome());
        assertEquals(1, store.intents.size());
        assertEquals(publishedBefore, published.size());
        assertEquals(IssuanceOutcomes.REJECTED_LIVE_INTENT, store.commands.get(otherEvent).outcome());
    }

    // ---- B6b ----

    private static final UUID COMMAND_ID = UUID.fromString("b0000000-0000-0000-0000-000000000001");
    private static final UUID PROPOSED_INTENT = UUID.fromString("c0000000-0000-0000-0000-000000000001");

    private IssuanceCommand retry(UUID commandId, int attempt, Instant validUntil) {
        return IssuanceCommand.retryRequested(commandId, CLINIC, REQUEST, PROPOSED_INTENT, HOLD, DOCTOR, attempt,
                DEPOSIT, validUntil);
    }

    @Test
    void aRetryCommandCreatesTheIntentWithTheImposedIdAndAttemptAndIssues() {
        IssuanceReport report = service.handle(retry(COMMAND_ID, 2, VALID_UNTIL));

        assertEquals(IssuanceOutcomes.CREATED, report.outcome());
        InMemoryIssuanceStore.Row row = store.row(PROPOSED_INTENT);
        assertEquals(2, row.intent.attemptNumber());
        assertEquals(COMMAND_ID, row.sourceEventId);
        assertEquals(PaymentIntentStatus.ISSUED, row.status);
        PaymentCodiIssuedEvent issued = events(DomainEventRoutingKeys.PAYMENT_CODI_ISSUED, PaymentCodiIssuedEvent.class).get(0);
        assertEquals(PROPOSED_INTENT, issued.intentId());
        assertEquals(2, issued.attemptNumber());
        assertEquals(2, preQrRequests.get(0).attemptNumber());
    }

    @Test
    void aRetryOverALiveIntentIsRejectedWithRetryRejectedAndNeverCreatesTheProposedIntent() {
        service.handle(resolved());
        published.clear();

        IssuanceReport report = service.handle(retry(COMMAND_ID, 2, VALID_UNTIL));

        assertEquals(IssuanceOutcomes.REJECTED_LIVE_INTENT, report.outcome());
        assertNull(store.row(PROPOSED_INTENT));
        PaymentRetryRejectedEvent rejected =
                events(DomainEventRoutingKeys.PAYMENT_RETRY_REJECTED, PaymentRetryRejectedEvent.class).get(0);
        assertEquals(PROPOSED_INTENT, rejected.intentId());
        assertEquals(2, rejected.attemptNumber());
        assertEquals(REQUEST, rejected.requestId());
        assertEquals("LIVE_INTENT_EXISTS", rejected.reason());
        assertEquals(PaymentEventIds.eventId(COMMAND_ID, "retry.rejected"), rejected.eventId());
        assertEquals(1, published.size());
    }

    @Test
    void replayingTheRejectedRetryAfterTheLiveIntentIsReleasedStillRejectsAndNeverCreatesTheIntent() {
        service.handle(resolved());
        service.handle(retry(COMMAND_ID, 2, VALID_UNTIL));
        // el intent vivo se libera (p. ej. CLOSED tras conciliar)
        store.casStatus(derivedIntent(), PaymentIntentStatus.ISSUED, PaymentIntentStatus.EXPIRED, null);
        store.casStatus(derivedIntent(), PaymentIntentStatus.EXPIRED, PaymentIntentStatus.CLOSED, null);
        published.clear();

        IssuanceReport replay = service.handle(retry(COMMAND_ID, 2, VALID_UNTIL));

        assertTrue(replay.replay());
        assertEquals(IssuanceOutcomes.REJECTED_LIVE_INTENT, replay.outcome());
        assertNull(store.row(PROPOSED_INTENT));
        List<PaymentRetryRejectedEvent> again =
                events(DomainEventRoutingKeys.PAYMENT_RETRY_REJECTED, PaymentRetryRejectedEvent.class);
        assertEquals(1, again.size());
        assertEquals(PaymentEventIds.eventId(COMMAND_ID, "retry.rejected"), again.get(0).eventId());
    }

    @Test
    void anExpiredRetryCommandIsRejectedWithoutIntentAndTheReplayDoesNotCreateOneEvenIfItWouldNowBeValid() {
        clock.set(VALID_UNTIL.plusSeconds(1));
        IssuanceReport first = service.handle(retry(COMMAND_ID, 2, VALID_UNTIL));

        assertEquals(IssuanceOutcomes.REJECTED_EXPIRED, first.outcome());
        assertTrue(store.intents.isEmpty());
        assertTrue(calls.isEmpty());
        PaymentRetryRejectedEvent rejected =
                events(DomainEventRoutingKeys.PAYMENT_RETRY_REJECTED, PaymentRetryRejectedEvent.class).get(0);
        assertEquals(PaymentCodiFailedEvent.REQUEST_EXPIRED, rejected.reason());
        assertEquals(PROPOSED_INTENT, rejected.intentId());

        clock.set(NOW);
        IssuanceReport replay = service.handle(retry(COMMAND_ID, 2, VALID_UNTIL));

        assertTrue(replay.replay());
        assertEquals(IssuanceOutcomes.REJECTED_EXPIRED, replay.outcome());
        assertTrue(store.intents.isEmpty());
        assertTrue(calls.isEmpty());
    }

    @Test
    void aRetryForAnAttemptThatAlreadyExistsIsRejected() {
        service.handle(resolved());
        store.casStatus(derivedIntent(), PaymentIntentStatus.ISSUED, PaymentIntentStatus.EXPIRED, null);
        store.casStatus(derivedIntent(), PaymentIntentStatus.EXPIRED, PaymentIntentStatus.CLOSED, null);

        IssuanceReport report = service.handle(retry(COMMAND_ID, 1, VALID_UNTIL));

        assertEquals(IssuanceOutcomes.REJECTED_ATTEMPT_EXISTS, report.outcome());
        assertEquals("ATTEMPT_ALREADY_EXISTS",
                events(DomainEventRoutingKeys.PAYMENT_RETRY_REJECTED, PaymentRetryRejectedEvent.class).get(0).reason());
    }

    // ---- validacion de comandos y privacidad ----

    @Test
    void commandsAreValidated() {
        assertThrows(NullPointerException.class, () -> IssuanceCommand.requestResolved(null, CLINIC, REQUEST, HOLD, DOCTOR,
                DEPOSIT, VALID_UNTIL));
        assertThrows(IllegalArgumentException.class, () -> IssuanceCommand.requestResolved(EVENT_ID, CLINIC, REQUEST,
                HOLD, DOCTOR, 0, VALID_UNTIL));
        assertThrows(IllegalArgumentException.class, () -> retry(COMMAND_ID, 0, VALID_UNTIL));
    }

    @Test
    void payerContactNeverPrintsThePhoneOrThePatient() {
        String text = new PayerContact(PATIENT, "5512345678").toString();

        assertFalse(text.contains("5512345678"));
        assertFalse(text.contains(PATIENT.toString()));
    }

    @Test
    void eventIdsAreDeterministicAndDistinctPerPurpose() {
        UUID a = PaymentEventIds.eventId(EVENT_ID, "failed");

        assertEquals(a, PaymentEventIds.eventId(EVENT_ID, "failed"));
        assertFalse(a.equals(PaymentEventIds.eventId(EVENT_ID, "issued")));
        assertEquals(5, PaymentEventIds.intentIdFor(EVENT_ID).version());
        assertNotNull(PaymentEventIds.intentIdFor(EVENT_ID));
    }

    @Test
    void theSettingsRejectNonsense() {
        DepositLimits limits = new DepositLimits(100L, Duration.ofSeconds(3600));
        assertThrows(IllegalArgumentException.class,
                () -> new IssuanceSettings(PeyChargeMode.QR, -1, Duration.ofMinutes(10), limits, "x"));
        assertThrows(IllegalArgumentException.class,
                () -> new IssuanceSettings(PeyChargeMode.QR, 0, Duration.ofSeconds(-1), limits, "x"));
        assertThrows(IllegalArgumentException.class,
                () -> new IssuanceSettings(PeyChargeMode.QR, 0, Duration.ofMinutes(1), limits, " "));
        assertThrows(IllegalArgumentException.class,
                () -> new IssuanceSettings(PeyChargeMode.QR, 0, Duration.ofMinutes(1), limits, "x".repeat(41)));
    }

    /** Reloj mutable para fijar el instante de cada prueba. */
    private static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void set(Instant instant) {
            this.now = instant;
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
