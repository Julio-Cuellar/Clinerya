"""Pruebas de liveness y readiness desacoplados (contrato J-R10)."""

from __future__ import annotations

from fastapi.testclient import TestClient

from app.config import Settings
from app.health import ReadinessState
from app.main import create_app


def test_health_live_is_always_up_even_when_rabbitmq_is_down(base_settings: Settings) -> None:
    """Liveness nunca depende de RabbitMQ para no bloquear PRE_QR."""
    app = create_app(
        settings=base_settings,
        readiness=ReadinessState(policy_version="v1.0.0", rabbitmq_ready=False),
    )
    client = TestClient(app)

    live_resp = client.get("/internal/v1/health/live")
    assert live_resp.status_code == 200
    assert live_resp.json() == {"status": "UP"}


def test_health_ready_returns_503_when_rabbitmq_is_down(base_settings: Settings) -> None:
    """Readiness reporta 503 DOWN cuando el consumidor RabbitMQ no está conectado."""
    app = create_app(
        settings=base_settings,
        readiness=ReadinessState(policy_version="v1.0.0", rabbitmq_ready=False),
    )
    client = TestClient(app)

    ready_resp = client.get("/internal/v1/health/ready")
    assert ready_resp.status_code == 503
    assert ready_resp.json() == {
        "status": "DOWN",
        "rabbitmq": "DOWN",
        "policyVersion": "v1.0.0",
    }


def test_health_ready_returns_200_with_dynamic_probe(base_settings: Settings) -> None:
    """Readiness refleja en vivo el estado de conexión del probe de RabbitMQ."""
    broker_state = {"connected": True}
    app = create_app(
        settings=base_settings,
        readiness=ReadinessState(
            policy_version="v1.0.0",
            rabbitmq_probe=lambda: broker_state["connected"],
        ),
    )
    client = TestClient(app)

    up_resp = client.get("/internal/v1/health/ready")
    assert up_resp.status_code == 200
    assert up_resp.json() == {
        "status": "UP",
        "rabbitmq": "UP",
        "policyVersion": "v1.0.0",
    }

    broker_state["connected"] = False
    down_resp = client.get("/internal/v1/health/ready")
    assert down_resp.status_code == 503
    assert down_resp.json()["rabbitmq"] == "DOWN"
