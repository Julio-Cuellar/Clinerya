import json
from pathlib import Path

import pytest

from antifraud.rules import assess_post, assess_pre
from antifraud.rules import _decision


CONTRACT = Path(__file__).parents[2] / "docs" / "contracts" / "antifraud"


def fixture(name):
    return json.loads((CONTRACT / "fixtures" / name).read_text())


@pytest.mark.parametrize(
    ("request_name", "response_name"),
    [
        ("pre-qr-request.allow.json", "pre-qr-response.allow.json"),
        ("pre-qr-request.review.json", "pre-qr-response.review.json"),
        ("pre-qr-request.block.json", "pre-qr-response.block.json"),
        ("pre-qr-request.one-cent.json", "pre-qr-response.allow.json"),
    ],
)
def test_pre_rules_match_frozen_fixtures(request_name, response_name):
    result = assess_pre(fixture(request_name))
    expected = fixture(response_name)
    assert (result.decision, result.score, result.reasonCodes) == (
        expected["decision"], expected["score"], expected["reasonCodes"]
    )


@pytest.mark.parametrize(
    ("request_name", "completed_name"),
    [
        ("fraud-assessment-requested.allow.json", "fraud-assessment-completed.allow.json"),
        ("fraud-assessment-requested.review.json", "fraud-assessment-completed.review.json"),
        ("fraud-assessment-requested.block.json", "fraud-assessment-completed.block.json"),
    ],
)
def test_post_rules_match_frozen_fixtures(request_name, completed_name):
    event = fixture(request_name)
    expected = fixture(completed_name)
    result = assess_post(event)
    assert (result.decision, result.score, result.reason_codes) == (
        expected["decision"], expected["score"], expected["reasonCodes"]
    )


def test_post_late_payment_takes_precedence_over_expired_hold():
    event = fixture("fraud-assessment-requested.review.json")
    event["holdStillValid"] = False
    result = assess_post(event)
    assert result.reason_codes == ["LATE_PAYMENT_AFTER_EXPIRY"]
    assert result.score == 55


def test_allow_without_reasons_is_zero_and_score_is_capped():
    event = fixture("fraud-assessment-requested.allow.json")
    assert assess_post(event).score == 0
    event["paidAmountCents"] = 0
    event["signals"]["previousWebhooksForIntent"] = 20
    result = assess_post(event)
    assert result.score == 100
    assert result.decision == "BLOCK"


@pytest.mark.parametrize(
    ("score", "decision"),
    [(39, "ALLOW"), (40, "REVIEW"), (69, "REVIEW"), (70, "BLOCK")],
)
def test_policy_threshold_boundaries(score, decision):
    assert _decision(score, ["test"]).decision == decision


def test_late_payment_reason_excludes_hold_expired_reason():
    event = fixture("fraud-assessment-requested.review.json")
    event["holdStillValid"] = False
    result = assess_post(event)
    assert "LATE_PAYMENT_AFTER_EXPIRY" in result.reason_codes
    assert "HOLD_EXPIRED_AT_PAYMENT" not in result.reason_codes


def test_paid_at_controls_lateness_not_intent_status_or_delivery_time():
    event = fixture("fraud-assessment-requested.allow.json")
    event["intentStatusAtWebhook"] = "EXPIRED"
    event["holdStillValid"] = True
    result = assess_post(event)
    assert "LATE_PAYMENT_AFTER_EXPIRY" not in result.reason_codes


def test_hold_expiry_reason_when_payment_is_not_late():
    event = fixture("fraud-assessment-requested.allow.json")
    event["holdStillValid"] = False
    result = assess_post(event)
    assert result.reason_codes == ["HOLD_EXPIRED_AT_PAYMENT"]


def test_max_reissues_allows_initial_attempt_plus_configured_reissues():
    request = fixture("pre-qr-request.allow.json")
    request["maxReissues"] = 2
    request["attemptNumber"] = 3
    assert assess_pre(request).reasonCodes == []
    request["attemptNumber"] = 4
    result = assess_pre(request)
    assert result.reasonCodes == ["MAX_REISSUES_EXCEEDED"]
    assert result.score == 70

