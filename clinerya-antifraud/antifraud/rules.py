"""Pure, deterministic rule evaluation using integer cent values."""

from dataclasses import dataclass
from datetime import datetime, timezone
from typing import Any

from antifraud.models import AssessmentCompleted, AssessmentRequested, PreQrRequest, PreQrResponse


POLICY_VERSION = "v1.0.0"


@dataclass(frozen=True)
class RuleResult:
    decision: str
    score: int
    reason_codes: list[str]


def _decision(score: int, reasons: list[str]) -> RuleResult:
    if not reasons:
        score = 0
    score = min(100, max(0, int(score)))
    decision = "ALLOW" if score < 40 else "REVIEW" if score < 70 else "BLOCK"
    return RuleResult(decision, score, reasons)


def evaluate_pre(request: PreQrRequest) -> RuleResult:
    """Evaluate PRE_QR signals without I/O, clocks, or mutable state."""
    reasons: list[str] = []
    score = 0
    signals = request.signals
    if request.amountCents != request.expectedAmountCents:
        reasons.append("AMOUNT_MISMATCH_PRE_QR")
        score += 100
    # maxReissues counts reissues beyond the initial attempt.
    if request.attemptNumber > request.maxReissues + 1:
        reasons.append("MAX_REISSUES_EXCEEDED")
        # No rule weight is specified; use the lowest score in BLOCK.
        score += 70
    if signals.patientUnpaidIntents24h >= 3:
        reasons.append("EXCESSIVE_UNPAID_INTENTS_24H")
        score += 45
    # Expired-hold and clinic-velocity thresholds are not specified by v1.0.
    return _decision(score, reasons)


def assess_pre(payload: dict[str, Any] | PreQrRequest) -> PreQrResponse:
    request = payload if isinstance(payload, PreQrRequest) else PreQrRequest.model_validate(payload)
    result = evaluate_pre(request)
    return PreQrResponse(
        assessmentId=_uuid5(str(request.requestId)),
        requestId=request.requestId,
        paymentIntentId=request.paymentIntentId,
        decision=result.decision,
        score=result.score,
        reasonCodes=result.reason_codes,
        evaluatedAt=datetime.now(timezone.utc),
    )


def evaluate_post(request: AssessmentRequested) -> RuleResult:
    """Evaluate POST_WEBHOOK signals with late-payment precedence."""
    reasons: list[str] = []
    score = 0
    if request.expectedAmountCents != request.paidAmountCents:
        reasons.append("POST_AMOUNT_MISMATCH")
        score += 100
    if request.signals.previousWebhooksForIntent > 0:
        reasons.append("DUPLICATE_PAYMENT_WEBHOOK")
        # A repeat webhook is treated as high risk; use the lowest BLOCK score.
        score += 70
    late = request.paidAt > request.intentExpiresAt
    if late:
        reasons.append("LATE_PAYMENT_AFTER_EXPIRY")
        score += 55
    elif not request.holdStillValid:
        reasons.append("HOLD_EXPIRED_AT_PAYMENT")
        # No weight is specified; use the lowest score that requires review.
        score += 40
    # No threshold for the frequency signal is published in the v1.0 contract.
    return _decision(score, reasons)


def assess_post(payload: dict[str, Any] | AssessmentRequested) -> RuleResult:
    request = payload if isinstance(payload, AssessmentRequested) else AssessmentRequested.model_validate(payload)
    return evaluate_post(request)


def completed_event(request: AssessmentRequested, result: RuleResult) -> AssessmentCompleted:
    """Build the POST result with contract UUIDv5 event identity."""
    from uuid import UUID, uuid5

    namespace = UUID("7c9e6679-7425-40de-944b-e07fc1f90ae7")
    return AssessmentCompleted(
        eventId=uuid5(namespace, str(request.eventId)),
        correlationEventId=request.eventId,
        paymentIntentId=request.paymentIntentId,
        clinicId=request.clinicId,
        decision=result.decision,
        score=result.score,
        reasonCodes=result.reason_codes,
        evaluatedAt=datetime.now(timezone.utc),
    )


def _uuid5(value: str):
    from uuid import UUID, uuid5

    return uuid5(UUID("7c9e6679-7425-40de-944b-e07fc1f90ae7"), value)

