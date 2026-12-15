"""Endpoints de liveness y readiness separados (contrato J-R10).

``/internal/v1/health/live`` responde siempre UP mientras el proceso FastAPI esté
vivo y NO depende de RabbitMQ, para que un corte del broker nunca cierre el
endpoint síncrono ``PRE_QR``. ``/internal/v1/health/ready`` refleja el estado
del consumidor RabbitMQ (que se conectará en K5) y la versión de política.
"""

from __future__ import annotations

from dataclasses import dataclass
from typing import Callable, Optional

from fastapi import APIRouter, Request, Response, status

from app.schemas import HealthLiveResponse, HealthReadyResponse

router = APIRouter(prefix="/internal/v1/health", tags=["health"])


@dataclass
class ReadinessState:
    """Estado observable de readiness del worker RabbitMQ."""

    policy_version: str = "v1.0.0"
    rabbitmq_ready: bool = False
    rabbitmq_probe: Optional[Callable[[], bool]] = None

    def is_rabbitmq_up(self) -> bool:
        """Consulta el probe dinámico si existe o el indicador booleano local."""
        if self.rabbitmq_probe is not None:
            return bool(self.rabbitmq_probe())
        return self.rabbitmq_ready


@router.get(
    "/live",
    response_model=HealthLiveResponse,
    response_model_by_alias=True,
    summary="Liveness del proceso FastAPI",
    description="Confirma que el proceso HTTP está vivo. Independiente de RabbitMQ.",
)
def health_live() -> HealthLiveResponse:
    """Devuelve 200 UP siempre que el servidor HTTP pueda atender peticiones."""
    return HealthLiveResponse(status="UP")


@router.get(
    "/ready",
    response_model=HealthReadyResponse,
    response_model_by_alias=True,
    summary="Readiness del consumidor RabbitMQ",
    description=(
        "Devuelve 200 cuando el consumidor RabbitMQ está listo y 503 cuando el "
        "broker no está disponible."
    ),
)
def health_ready(request: Request, response: Response) -> HealthReadyResponse:
    """Reporta readiness del worker RabbitMQ sin bloquear el endpoint PRE_QR."""
    state: ReadinessState = request.app.state.readiness
    rabbit_up = state.is_rabbitmq_up()
    if not rabbit_up:
        response.status_code = status.HTTP_503_SERVICE_UNAVAILABLE
    return HealthReadyResponse(
        status="UP" if rabbit_up else "DOWN",
        rabbitmq="UP" if rabbit_up else "DOWN",
        policyVersion=state.policy_version,
    )
