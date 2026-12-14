package com.jclinical.payments.domain.intent;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

import static com.jclinical.payments.domain.intent.PaymentIntentStatus.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tabla de transiciones legales de plan v4.19 §4. La tabla esperada se escribe aquí a mano,
 * independiente de la implementación: toda pareja (desde, hacia) que no esté listada debe fallar.
 */
class PaymentIntentTransitionsTest {

    /**
     * Todo estado vivo con un pago posible puede pasar a REVIEW_REQUIRED. {@code ASSESSING} e
     * {@code ISSUING} no: aún no existe un cobro que pagar y un webhook recibido en {@code ISSUING}
     * se queda {@code RECEIVED} hasta {@code ISSUED} (F-04). Decisión de B14 sobre la duda de la ola 1.
     */
    private static final Map<PaymentIntentStatus, Set<PaymentIntentStatus>> EXPECTED = Map.ofEntries(
            Map.entry(QUEUED, EnumSet.of(ASSESSING, ISSUE_FAILED)),
            Map.entry(ASSESSING, EnumSet.of(ISSUING, ISSUE_FAILED)),
            Map.entry(ISSUING, EnumSet.of(ISSUED, ISSUE_FAILED, UNKNOWN, CANCELLED)),
            Map.entry(ISSUED, EnumSet.of(RISK_PENDING, EXPIRED, CANCELLED, REVIEW_REQUIRED)),
            Map.entry(ISSUE_FAILED, EnumSet.noneOf(PaymentIntentStatus.class)),
            Map.entry(UNKNOWN, EnumSet.of(ISSUED, ISSUE_FAILED, REVIEW_REQUIRED, RISK_PENDING)),
            Map.entry(RISK_PENDING, EnumSet.of(PAID, REVIEW_REQUIRED)),
            Map.entry(PAID, EnumSet.of(REVIEW_REQUIRED)),
            Map.entry(REVIEW_REQUIRED, EnumSet.of(PAID, CLOSED)),
            Map.entry(EXPIRED, EnumSet.of(CLOSED, REVIEW_REQUIRED, RISK_PENDING)),
            Map.entry(CANCELLED, EnumSet.of(CLOSED, REVIEW_REQUIRED)),
            Map.entry(CLOSED, EnumSet.noneOf(PaymentIntentStatus.class)));

    @Test
    void theStateSetIsExactlyTheOneOfSection4() {
        assertEquals(
                Set.of("QUEUED", "ASSESSING", "ISSUING", "ISSUED", "ISSUE_FAILED", "UNKNOWN", "RISK_PENDING",
                        "PAID", "REVIEW_REQUIRED", "EXPIRED", "CANCELLED", "CLOSED"),
                java.util.Arrays.stream(values()).map(Enum::name).collect(java.util.stream.Collectors.toSet()));
    }

    @Test
    void theExpectedTableCoversEveryState() {
        assertEquals(EnumSet.allOf(PaymentIntentStatus.class), EXPECTED.keySet());
    }

    @ParameterizedTest
    @EnumSource(PaymentIntentStatus.class)
    void everyPairIsAllowedExactlyWhenListed(PaymentIntentStatus from) {
        for (PaymentIntentStatus to : PaymentIntentStatus.values()) {
            boolean expected = EXPECTED.get(from).contains(to);
            assertEquals(expected, PaymentIntentTransitions.isAllowed(from, to),
                    from + " -> " + to + (expected ? " debe ser legal" : " debe ser ilegal"));
        }
    }

    @ParameterizedTest
    @EnumSource(PaymentIntentStatus.class)
    void allowedFromReturnsTheExpectedSet(PaymentIntentStatus from) {
        assertEquals(EXPECTED.get(from), PaymentIntentTransitions.allowedFrom(from));
    }

    @ParameterizedTest
    @EnumSource(PaymentIntentStatus.class)
    void aStateNeverTransitionsToItself(PaymentIntentStatus status) {
        assertFalse(PaymentIntentTransitions.isAllowed(status, status));
    }

    @Test
    void requireAllowedAcceptsLegalTransitions() {
        PaymentIntentTransitions.requireAllowed(QUEUED, ASSESSING);
        PaymentIntentTransitions.requireAllowed(QUEUED, ISSUE_FAILED);
        PaymentIntentTransitions.requireAllowed(ASSESSING, ISSUING);
        PaymentIntentTransitions.requireAllowed(ISSUING, UNKNOWN);
        PaymentIntentTransitions.requireAllowed(REVIEW_REQUIRED, CLOSED);
    }

    @Test
    void queuedNeverBecomesAmbiguousOrRequiresReview() {
        assertFalse(PaymentIntentTransitions.isAllowed(QUEUED, UNKNOWN));
        assertFalse(PaymentIntentTransitions.isAllowed(QUEUED, REVIEW_REQUIRED));
        assertFalse(PaymentIntentTransitions.isReviewAllowed(QUEUED, ReviewTrigger.SLOT_LOST));
    }

    @Test
    void requireAllowedRejectsIllegalOnesWithAnErrorThatNamesBothStates() {
        IllegalPaymentIntentTransitionException error = assertThrows(IllegalPaymentIntentTransitionException.class,
                () -> PaymentIntentTransitions.requireAllowed(CLOSED, ISSUING));
        assertEquals(CLOSED, error.from());
        assertEquals(ISSUING, error.to());
        assertTrue(error.getMessage().contains("CLOSED") && error.getMessage().contains("ISSUING"));
    }

    @Test
    void nullArgumentsAreRejected() {
        assertThrows(NullPointerException.class, () -> PaymentIntentTransitions.isAllowed(null, ISSUING));
        assertThrows(NullPointerException.class, () -> PaymentIntentTransitions.isAllowed(ISSUING, null));
        assertThrows(NullPointerException.class, () -> PaymentIntentTransitions.allowedFrom(null));
        assertThrows(NullPointerException.class, () -> PaymentIntentTransitions.requireAllowed(null, null));
    }

    @Test
    void allowedFromReturnsACopyThatCannotCorruptTheTable() {
        Set<PaymentIntentStatus> copy = PaymentIntentTransitions.allowedFrom(ASSESSING);
        try {
            copy.add(PAID);
        } catch (UnsupportedOperationException ignored) {
            // también es válido que sea inmodificable
        }
        assertFalse(PaymentIntentTransitions.isAllowed(ASSESSING, PAID));
    }

    @Test
    void liveStatesAreEveryStateExceptIssueFailedAndClosed() {
        // Es el mismo predicado del índice único parcial de M-unknown.
        Set<PaymentIntentStatus> live = EnumSet.allOf(PaymentIntentStatus.class);
        live.remove(ISSUE_FAILED);
        live.remove(CLOSED);
        for (PaymentIntentStatus status : PaymentIntentStatus.values()) {
            assertEquals(live.contains(status), status.isLive(), status.name());
        }
    }

    @Test
    void onlyIssueFailedAndClosedAreTerminalForTheIntentAndFreeTheRequest() {
        for (PaymentIntentStatus status : PaymentIntentStatus.values()) {
            assertEquals(status == ISSUE_FAILED || status == CLOSED, !status.isLive(), status.name());
            assertEquals(!status.isLive(), PaymentIntentTransitions.allowedFrom(status).isEmpty(), status.name());
        }
    }

    @Test
    void newIntentsStartInAssessing() {
        assertEquals(ASSESSING, PaymentIntentTransitions.INITIAL_STATUS);
    }

    @Test
    void databaseValuesRoundTrip() {
        for (PaymentIntentStatus status : PaymentIntentStatus.values()) {
            assertEquals(status, PaymentIntentStatus.fromDatabase(status.name()));
        }
        assertThrows(IllegalArgumentException.class, () -> PaymentIntentStatus.fromDatabase("PENDING"));
        assertThrows(NullPointerException.class, () -> PaymentIntentStatus.fromDatabase(null));
    }

    // ---- motivos de revisión (B14): PAID → REVIEW_REQUIRED solo por SLOT_LOST ----

    @Test
    void aDuplicatePaymentNeverSendsAnyIntentToReview() {
        for (PaymentIntentStatus status : PaymentIntentStatus.values()) {
            assertFalse(PaymentIntentTransitions.isReviewAllowed(status, ReviewTrigger.DUPLICATE_PAYMENT), status.name());
        }
    }

    @Test
    void aPaidIntentGoesBackToReviewOnlyBecauseOfSlotLost() {
        for (ReviewTrigger trigger : ReviewTrigger.values()) {
            assertEquals(trigger == ReviewTrigger.SLOT_LOST,
                    PaymentIntentTransitions.isReviewAllowed(PAID, trigger), trigger.name());
        }
    }

    @Test
    void everyOtherTriggerFollowsThePlainTransitionTable() {
        for (PaymentIntentStatus from : PaymentIntentStatus.values()) {
            if (from == PAID) {
                continue;
            }
            for (ReviewTrigger trigger : ReviewTrigger.values()) {
                boolean expected = trigger != ReviewTrigger.DUPLICATE_PAYMENT
                        && EXPECTED.get(from).contains(REVIEW_REQUIRED);
                assertEquals(expected, PaymentIntentTransitions.isReviewAllowed(from, trigger),
                        from + " / " + trigger);
            }
        }
    }

    @Test
    void requireReviewAllowedNamesTheStateAndTheTrigger() {
        PaymentIntentTransitions.requireReviewAllowed(PAID, ReviewTrigger.SLOT_LOST);
        IllegalPaymentIntentTransitionException error = assertThrows(IllegalPaymentIntentTransitionException.class,
                () -> PaymentIntentTransitions.requireReviewAllowed(PAID, ReviewTrigger.DUPLICATE_PAYMENT));
        assertTrue(error.getMessage().contains("PAID") && error.getMessage().contains("DUPLICATE_PAYMENT"));
        assertThrows(NullPointerException.class, () -> PaymentIntentTransitions.isReviewAllowed(PAID, null));
    }
}
