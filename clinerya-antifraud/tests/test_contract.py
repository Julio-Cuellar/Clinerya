import hashlib
import hmac
import json
from pathlib import Path

import pytest
from pydantic import ValidationError

from antifraud.models import AssessmentCompleted, AssessmentRequested, PreQrRequest
from antifraud.rules import assess_post, completed_event


CONTRACT = Path(__file__).parents[2] / "docs" / "contracts" / "antifraud"


def fixture(name):
    return json.loads((CONTRACT / "fixtures" / name).read_text())


def test_frozen_patient_hmac_test_vector():
    key = b"clinerya-antifraud-test-hmac-secret-v1"
    message = (
        "2c8e1a40-1111-4444-8888-1234567890ab:"
        "c4d5e6f7-4444-4444-8888-1234567890aa"
    ).encode("utf-8")
    digest = hmac.new(key, message, hashlib.sha256).hexdigest()
    assert digest == "d47fa2a6db32613347f906babf5a64373fce80dfb5e5741ab304c53822e46cd3"
    assert fixture("pre-qr-request.allow.json")["patientHmac"] == digest


@pytest.mark.parametrize(
    ("model", "filename"),
    [
        (PreQrRequest, "pre-qr-request.allow.json"),
        (AssessmentRequested, "fraud-assessment-requested.allow.json"),
    ],
)
def test_contract_models_reject_unknown_fields(model, filename):
    payload = fixture(filename)
    payload["unexpected"] = True
    with pytest.raises(ValidationError):
        model.model_validate(payload)


def test_contract_rejects_naive_requested_timestamp():
    payload = fixture("pre-qr-request.allow.json")
    payload["requestedAt"] = "2026-12-09T15:00:00"
    with pytest.raises(ValidationError):
        PreQrRequest.model_validate(payload)


@pytest.mark.parametrize("decision", ["allow", "review", "block"])
def test_python_post_worker_output_matches_shared_fixture_fields(decision):
    requested = AssessmentRequested.model_validate(fixture(f"fraud-assessment-requested.{decision}.json"))
    result = completed_event(requested, assess_post(requested))
    actual = result.model_dump(mode="json")
    expected = fixture(f"fraud-assessment-completed.{decision}.json")
    # evaluatedAt is intentionally generated per execution; all contract fields match.
    actual.pop("evaluatedAt")
    expected.pop("evaluatedAt")
    assert actual == expected
    assert AssessmentCompleted.model_validate(actual | {"evaluatedAt": "2026-12-09T15:00:00Z"})


def test_python_contract_json_round_trip_preserves_camel_case_and_integer_cents():
    fixture_bytes = (CONTRACT / "fixtures" / "pre-qr-request.one-cent.json").read_bytes()
    model = PreQrRequest.model_validate_json(fixture_bytes)
    encoded = json.loads(model.model_dump_json(by_alias=True))
    assert encoded["amountCents"] == 1
    assert "amount_cents" not in encoded
    assert encoded == fixture("pre-qr-request.one-cent.json")
