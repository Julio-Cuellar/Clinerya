"""Pruebas de bitácora JSON estructurada sin PII ni secretos (IT-08)."""

from __future__ import annotations

import io
import json
import logging

from fastapi.testclient import TestClient

from app.config import Settings
from app.logging_config import REDACTED_VALUE, JsonNoPiiFormatter, sanitize_text, sanitize_value
from app.main import REQUEST_ID_HEADER, create_app
from app.security import SERVICE_TOKEN_HEADER
from tests.conftest import TEST_CURRENT_TOKEN


def test_json_formatter_outputs_single_line_and_redacts_pii() -> None:
    """El formateador JSON oculta claves sensibles y patrones de PII en el texto."""
    formatter = JsonNoPiiFormatter()
    record = logging.LogRecord(
        name="clinerya.antifraud",
        level=logging.INFO,
        pathname=__file__,
        lineno=1,
        msg="Paciente juan@example.com tel 5512345678 Bearer abc.def.ghi",
        args=(),
        exc_info=None,
    )
    record.extra_fields = {
        "requestId": "9b1deb4d-3b7d-4bad-9bdd-2b0d7b3dcb6d",
        "patientHmac": "d47fa2a6db32613347f906babf5a64373fce80dfb5e5741ab304c53822e46cd3",
        "x-service-token": TEST_CURRENT_TOKEN,
        "phoneNumber": "5512345678",
        "nested": {"email": "privado@clinica.mx", "decision": "ALLOW"},
    }

    rendered = formatter.format(record)
    assert "\n" not in rendered
    parsed = json.loads(rendered)

    assert parsed["level"] == "INFO"
    assert "juan@example.com" not in parsed["message"]
    assert "5512345678" not in parsed["message"]
    assert "abc.def.ghi" not in parsed["message"]
    assert parsed["x-service-token"] == REDACTED_VALUE
    assert parsed["phoneNumber"] == REDACTED_VALUE
    assert parsed["nested"]["email"] == REDACTED_VALUE
    assert parsed["nested"]["decision"] == "ALLOW"
    assert parsed["requestId"] == "9b1deb4d-3b7d-4bad-9bdd-2b0d7b3dcb6d"
    assert parsed["patientHmac"].startswith("d47fa2a6")


def test_sanitize_helpers_cover_lists_and_plain_values() -> None:
    """Sanitiza listas y conserva valores numéricos o booleanos seguros."""
    cleaned = sanitize_value(
        [
            {"apiKey": "secret-123", "score": 45},
            "contacto@clinica.mx",
            True,
        ]
    )
    assert cleaned[0]["apiKey"] == REDACTED_VALUE
    assert cleaned[0]["score"] == 45
    assert cleaned[1] == REDACTED_VALUE
    assert cleaned[2] is True
    assert sanitize_text("ok sin pii") == "ok sin pii"


def test_http_middleware_logs_json_without_leaking_service_token(base_settings: Settings) -> None:
    """El middleware propaga X-Request-Id y nunca escribe X-Service-Token en el log."""
    stream = io.StringIO()
    app = create_app(settings=base_settings)

    capture_handler = logging.StreamHandler(stream)
    capture_handler.setFormatter(JsonNoPiiFormatter())
    app.state.logger.handlers = [capture_handler]

    client = TestClient(app)
    resp = client.get(
        "/internal/v1/health/live",
        headers={
            REQUEST_ID_HEADER: "req-test-123",
            SERVICE_TOKEN_HEADER: TEST_CURRENT_TOKEN,
        },
    )

    assert resp.status_code == 200
    assert resp.headers[REQUEST_ID_HEADER] == "req-test-123"

    log_line = stream.getvalue().strip()
    assert TEST_CURRENT_TOKEN not in log_line
    parsed = json.loads(log_line)
    assert parsed["requestId"] == "req-test-123"
    assert parsed["path"] == "/internal/v1/health/live"
    assert parsed["statusCode"] == 200
    assert isinstance(parsed["latencyMs"], float)
