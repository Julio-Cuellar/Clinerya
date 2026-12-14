import json
import logging
import asyncio
from pathlib import Path
from uuid import UUID, uuid5

import pytest
import httpx

from antifraud.api import JsonEventFormatter, create_app


CONTRACT = Path(__file__).parents[2] / "docs" / "contracts" / "antifraud"
NAMESPACE = UUID("7c9e6679-7425-40de-944b-e07fc1f90ae7")


def fixture(name):
    return json.loads((CONTRACT / "fixtures" / name).read_text())


@pytest.fixture
def client():
    return create_app(current_token="new-token", previous_token="old-token")


def request(app, method, path, **kwargs):
    async def send():
        async with httpx.AsyncClient(
            transport=httpx.ASGITransport(app=app), base_url="http://test"
        ) as client:
            return await client.request(method, path, **kwargs)

    return asyncio.run(send())


def test_health_live_and_ready_are_separate():
    app = create_app(current_token="new-token")
    assert request(app, "GET", "/health/live").status_code == 200
    assert request(app, "GET", "/health/ready").status_code == 200


def test_service_token_is_required_at_app_configuration(monkeypatch):
    monkeypatch.delenv("ANTIFRAUD_SERVICE_TOKEN", raising=False)
    with pytest.raises(RuntimeError):
        create_app()


@pytest.mark.parametrize("token", ["new-token", "old-token"])
def test_pre_qr_accepts_current_and_previous_service_token(client, token):
    response = request(client, "POST",
        "/internal/v1/assessments/pre-qr",
        json=fixture("pre-qr-request.allow.json"),
        headers={"Authorization": f"Bearer {token}"},
    )
    assert response.status_code == 200


def test_pre_qr_requires_token(client):
    assert request(client, "POST", "/internal/v1/assessments/pre-qr", json=fixture("pre-qr-request.allow.json")).status_code == 401


def test_pre_qr_rejects_extra_fields_and_returns_deterministic_uuid(client):
    body = fixture("pre-qr-request.allow.json")
    body["patientId"] = "must-not-leak"
    response = request(client, "POST",
        "/internal/v1/assessments/pre-qr",
        json=body,
        headers={"Authorization": "Bearer new-token"},
    )
    assert response.status_code == 422
    body.pop("patientId")
    response = request(client, "POST",
        "/internal/v1/assessments/pre-qr",
        json=body,
        headers={"Authorization": "Bearer new-token"},
    )
    assert response.status_code == 200
    assert response.json()["assessmentId"] == str(uuid5(NAMESPACE, body["requestId"]))


@pytest.mark.parametrize(
    ("request_name", "response_name"),
    [
        ("pre-qr-request.allow.json", "pre-qr-response.allow.json"),
        ("pre-qr-request.review.json", "pre-qr-response.review.json"),
        ("pre-qr-request.block.json", "pre-qr-response.block.json"),
    ],
)
def test_pre_qr_response_matches_contract_fixture(client, request_name, response_name):
    body = fixture(request_name)
    expected = fixture(response_name)
    response = request(
        client,
        "POST",
        "/internal/v1/assessments/pre-qr",
        json=body,
        headers={"Authorization": "Bearer new-token"},
    )
    result = response.json()
    assert response.status_code == 200
    for name in (
        "schemaVersion", "assessmentId", "requestId", "paymentIntentId", "stage",
        "decision", "score", "policyVersion", "reasonCodes",
    ):
        assert result[name] == expected[name]


def test_validation_error_does_not_echo_unknown_field_value(client):
    body = fixture("pre-qr-request.allow.json")
    body["email"] = "synthetic-patient@example.invalid"
    response = request(
        client,
        "POST",
        "/internal/v1/assessments/pre-qr",
        json=body,
        headers={"Authorization": "Bearer new-token"},
    )
    assert response.status_code == 422
    assert "synthetic-patient@example.invalid" not in response.text


def test_logs_do_not_contain_payload_or_token(caplog, client):
    body = fixture("pre-qr-request.allow.json")
    with caplog.at_level(logging.DEBUG):
        request(client, "POST",
            "/internal/v1/assessments/pre-qr",
            json=body,
            headers={"Authorization": "Bearer new-token"},
        )
    logged = " ".join(record.getMessage() for record in caplog.records)
    assert body["patientHmac"] not in logged
    assert body["paymentIntentId"] not in logged
    assert "new-token" not in logged


def test_json_log_formatter_emits_only_safe_fixed_fields():
    record = logging.LogRecord("antifraud", logging.INFO, "api.py", 1, "safe", (), None)
    record.safe_event = "pre_qr_assessment_completed"
    structured = json.loads(JsonEventFormatter().format(record))
    assert set(structured) == {"timestamp", "level", "event"}
    assert structured["event"] == "pre_qr_assessment_completed"


def test_metrics_endpoint_is_token_protected_and_contains_pre_qr_decision(client):
    response = request(client, "POST", "/internal/v1/assessments/pre-qr",
        json=fixture("pre-qr-request.allow.json"), headers={"Authorization": "Bearer new-token"})
    assert response.status_code == 200
    assert request(client, "GET", "/internal/metrics").status_code == 401
    metrics = request(client, "GET", "/internal/metrics", headers={"Authorization": "Bearer new-token"})
    assert metrics.status_code == 200
    assert metrics.headers["content-type"].startswith("text/plain")
    assert 'antifraud_evaluations_total{stage="PRE_QR",decision="ALLOW"}' in metrics.text
    assert "antifraud_pre_qr_latency_seconds_count " in metrics.text


def test_metrics_endpoint_accepts_previous_rotation_token(client):
    assert request(client, "GET", "/internal/metrics", headers={"Authorization": "Bearer old-token"}).status_code == 200

