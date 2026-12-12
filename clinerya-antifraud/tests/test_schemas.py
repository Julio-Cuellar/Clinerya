"""Pruebas de contrato estricto en camelCase contra las 13 fixtures congeladas de K0."""

from __future__ import annotations

import copy
import json
from datetime import datetime
from pathlib import Path
from typing import Any, Type

import pytest
from fastapi.testclient import TestClient
from pydantic import BaseModel, ValidationError

from app.config import Settings
from app.main import create_app
from app.schemas import (
    FraudAssessmentCompletedEvent,
    FraudAssessmentRequestedEvent,
    PreQrAssessmentRequest,
    PreQrAssessmentResponse,
)

FIXTURES_DIR = (
    Path(__file__).resolve().parents[2] / "docs" / "contracts" / "antifraud" / "fixtures"
)

FIXTURE_MODEL_MAP: list[tuple[str, Type[BaseModel]]] = [
    ("pre-qr-request.allow.json", PreQrAssessmentRequest),
    ("pre-qr-request.one-cent.json", PreQrAssessmentRequest),
    ("pre-qr-request.review.json", PreQrAssessmentRequest),
    ("pre-qr-request.block.json", PreQrAssessmentRequest),
    ("pre-qr-response.allow.json", PreQrAssessmentResponse),
    ("pre-qr-response.review.json", PreQrAssessmentResponse),
    ("pre-qr-response.block.json", PreQrAssessmentResponse),
    ("fraud-assessment-requested.allow.json", FraudAssessmentRequestedEvent),
    ("fraud-assessment-requested.review.json", FraudAssessmentRequestedEvent),
    ("fraud-assessment-requested.block.json", FraudAssessmentRequestedEvent),
    ("fraud-assessment-completed.allow.json", FraudAssessmentCompletedEvent),
    ("fraud-assessment-completed.review.json", FraudAssessmentCompletedEvent),
    ("fraud-assessment-completed.block.json", FraudAssessmentCompletedEvent),
]


def _normalize_iso_timestamps(data: dict[str, Any]) -> dict[str, Any]:
    """Normaliza marcas de tiempo ISO-8601 a instantes comparables en UTC."""
    normalized: dict[str, Any] = {}
    for key, value in data.items():
        if isinstance(value, dict):
            normalized[key] = _normalize_iso_timestamps(value)
        elif key.endswith("At") and isinstance(value, str):
            normalized[key] = datetime.fromisoformat(value.replace("Z", "+00:00"))
        else:
            normalized[key] = value
    return normalized


def _load_fixture(filename: str) -> dict[str, Any]:
    return json.loads((FIXTURES_DIR / filename).read_text(encoding="utf-8"))


@pytest.mark.parametrize("filename,model_cls", FIXTURE_MODEL_MAP)
def test_k0_fixture_round_trip(filename: str, model_cls: Type[BaseModel]) -> None:
    """Todas las 13 fixtures de K0 deben deserializarse y reserializarse sin pérdida."""
    raw = _load_fixture(filename)
    parsed = model_cls.model_validate(raw)
    dumped = parsed.model_dump(by_alias=True, mode="json")

    assert set(dumped.keys()) == set(raw.keys())
    assert _normalize_iso_timestamps(dumped) == _normalize_iso_timestamps(raw)


def test_rejects_extra_field_and_missing_field() -> None:
    """extra='forbid' rechaza cualquier campo adicional o faltante."""
    base = _load_fixture("pre-qr-request.allow.json")

    with_extra = copy.deepcopy(base)
    with_extra["unexpectedField"] = "nope"
    with pytest.raises(ValidationError):
        PreQrAssessmentRequest.model_validate(with_extra)

    with_nested_extra = copy.deepcopy(base)
    with_nested_extra["signals"]["extraSignal"] = 1
    with pytest.raises(ValidationError):
        PreQrAssessmentRequest.model_validate(with_nested_extra)

    missing_field = copy.deepcopy(base)
    del missing_field["patientHmac"]
    with pytest.raises(ValidationError):
        PreQrAssessmentRequest.model_validate(missing_field)


def test_rejects_snake_case_payload_keys() -> None:
    """El contrato exige camelCase estricto en el cable (populate_by_name=False)."""
    base = _load_fixture("pre-qr-request.allow.json")
    base["amount_cents"] = base.pop("amountCents")
    with pytest.raises(ValidationError):
        PreQrAssessmentRequest.model_validate(base)


@pytest.mark.parametrize("bad_version", ["2.0", "1.1", "0.9", "v1", "invalid"])
def test_rejects_unknown_or_incompatible_schema_version(bad_version: str) -> None:
    """Rechaza schemaVersion distinta de 1.0 o versión mayor desconocida."""
    base = _load_fixture("pre-qr-request.allow.json")
    base["schemaVersion"] = bad_version
    with pytest.raises(ValidationError):
        PreQrAssessmentRequest.model_validate(base)


def test_fastapi_returns_422_on_unknown_major_schema_version(base_settings: Settings) -> None:
    """FastAPI traduce el rechazo de schemaVersion mayor desconocida a HTTP 422."""
    app = create_app(settings=base_settings)

    @app.post("/internal/v1/_test-validate")
    def _validate(payload: PreQrAssessmentRequest) -> dict[str, str]:
        return {"schemaVersion": payload.schema_version}

    client = TestClient(app)
    bad_payload = _load_fixture("pre-qr-request.allow.json")
    bad_payload["schemaVersion"] = "2.0"

    resp = client.post("/internal/v1/_test-validate", json=bad_payload)
    assert resp.status_code == 422


def test_rejects_invalid_patient_hmac_and_non_int_cents() -> None:
    """Valida formato hexadecimal de 64 chars para patientHmac y StrictInt en centavos."""
    base = _load_fixture("pre-qr-request.allow.json")

    bad_hmac = copy.deepcopy(base)
    bad_hmac["patientHmac"] = "not-a-valid-sha256"
    with pytest.raises(ValidationError):
        PreQrAssessmentRequest.model_validate(bad_hmac)

    bool_cents = copy.deepcopy(base)
    bool_cents["amountCents"] = True
    with pytest.raises(ValidationError):
        PreQrAssessmentRequest.model_validate(bool_cents)

    float_cents = copy.deepcopy(base)
    float_cents["amountCents"] = 150.5
    with pytest.raises(ValidationError):
        PreQrAssessmentRequest.model_validate(float_cents)


def test_rejects_duplicate_reason_codes() -> None:
    """reasonCodes respeta uniqueItems: true en PRE_QR y POST_WEBHOOK."""
    pre_resp = _load_fixture("pre-qr-response.review.json")
    pre_resp["reasonCodes"] = ["CLINIC_VELOCITY_SPIKE", "CLINIC_VELOCITY_SPIKE"]
    with pytest.raises(ValidationError):
        PreQrAssessmentResponse.model_validate(pre_resp)

    post_resp = _load_fixture("fraud-assessment-completed.review.json")
    post_resp["reasonCodes"] = ["LATE_PAYMENT_AFTER_EXPIRY", "LATE_PAYMENT_AFTER_EXPIRY"]
    with pytest.raises(ValidationError):
        FraudAssessmentCompletedEvent.model_validate(post_resp)
