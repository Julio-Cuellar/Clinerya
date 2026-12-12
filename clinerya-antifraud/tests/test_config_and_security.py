"""Pruebas de configuración fail-fast y autenticación X-Service-Token con rotación."""

from __future__ import annotations

import pytest
from fastapi import Depends
from fastapi.testclient import TestClient
from pydantic import ValidationError

from app.config import Settings
from app.main import create_app
from app.security import SERVICE_TOKEN_HEADER, is_valid_service_token, require_service_token
from tests.conftest import TEST_CURRENT_TOKEN, TEST_PREVIOUS_TOKEN


def test_settings_fail_fast_without_service_token(monkeypatch: pytest.MonkeyPatch) -> None:
    """El servicio no debe arrancar si falta ANTIFRAUD_SERVICE_TOKEN."""
    monkeypatch.delenv("ANTIFRAUD_SERVICE_TOKEN", raising=False)
    monkeypatch.delenv("ANTIFRAUD_SERVICE_TOKEN_PREVIOUS", raising=False)
    with pytest.raises(ValidationError):
        Settings()


def test_settings_reject_blank_service_token() -> None:
    """Un token en blanco o solo espacios debe rechazarse al arrancar."""
    with pytest.raises(ValidationError):
        Settings(service_token="   ")


def test_settings_normalize_previous_token_and_log_level() -> None:
    """Normaliza token previo vacío a None y valida niveles de log permitidos."""
    cfg = Settings(
        service_token=TEST_CURRENT_TOKEN,
        service_token_previous="   ",
        log_level="debug",
    )
    assert cfg.service_token_previous is None
    assert cfg.log_level == "DEBUG"

    with pytest.raises(ValidationError):
        Settings(service_token=TEST_CURRENT_TOKEN, log_level="VERBOSE")


def test_is_valid_service_token_supports_rotation() -> None:
    """Acepta token vigente y previo; rechaza vacíos o distintos."""
    assert is_valid_service_token(TEST_CURRENT_TOKEN, TEST_CURRENT_TOKEN, TEST_PREVIOUS_TOKEN)
    assert is_valid_service_token(TEST_PREVIOUS_TOKEN, TEST_CURRENT_TOKEN, TEST_PREVIOUS_TOKEN)
    assert not is_valid_service_token("wrong-token", TEST_CURRENT_TOKEN, TEST_PREVIOUS_TOKEN)
    assert not is_valid_service_token(None, TEST_CURRENT_TOKEN, TEST_PREVIOUS_TOKEN)
    assert not is_valid_service_token("", TEST_CURRENT_TOKEN, TEST_PREVIOUS_TOKEN)


def test_require_service_token_dependency_on_protected_route(base_settings: Settings) -> None:
    """Valida HTTP 200 con token actual/previo y HTTP 401 si falta o es inválido."""
    app = create_app(settings=base_settings)

    @app.get("/internal/v1/_test-protected", dependencies=[Depends(require_service_token)])
    def _protected() -> dict[str, str]:
        return {"ok": "true"}

    client = TestClient(app)

    assert client.get("/internal/v1/_test-protected").status_code == 401
    assert (
        client.get(
            "/internal/v1/_test-protected",
            headers={SERVICE_TOKEN_HEADER: "invalid-token"},
        ).status_code
        == 401
    )
    assert (
        client.get(
            "/internal/v1/_test-protected",
            headers={SERVICE_TOKEN_HEADER: TEST_CURRENT_TOKEN},
        ).status_code
        == 200
    )
    assert (
        client.get(
            "/internal/v1/_test-protected",
            headers={SERVICE_TOKEN_HEADER: TEST_PREVIOUS_TOKEN},
        ).status_code
        == 200
    )
