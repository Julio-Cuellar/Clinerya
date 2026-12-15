"""Fábrica principal de la aplicación FastAPI para Clinerya Antifraude."""

from __future__ import annotations

import logging
import time
from typing import Awaitable, Callable, Optional
from uuid import uuid4

from fastapi import FastAPI, Request, Response

from app.config import Settings
from app.health import ReadinessState
from app.health import router as health_router
from app.logging_config import configure_logging

REQUEST_ID_HEADER = "X-Request-Id"


def create_app(
    settings: Optional[Settings] = None,
    readiness: Optional[ReadinessState] = None,
) -> FastAPI:
    """Construye la instancia FastAPI del servicio privado Antifraude.

    Args:
        settings: Configuración inyectada (útil en pruebas). Si se omite, se
            carga desde variables de entorno ``ANTIFRAUD_*`` y falla en arranque
            si falta ``ANTIFRAUD_SERVICE_TOKEN``.
        readiness: Estado de readiness del worker RabbitMQ.
    """
    active_settings = settings if settings is not None else Settings()
    logger = configure_logging(active_settings.log_level)

    app = FastAPI(
        title="Clinerya Antifraud Service",
        version=active_settings.policy_version,
        description=(
            "Microservicio privado y stateless de evaluación antifraude para "
            "pagos CoDi (contratos v1.0 PRE_QR y POST_WEBHOOK)."
        ),
    )
    app.state.settings = active_settings
    app.state.readiness = (
        readiness
        if readiness is not None
        else ReadinessState(policy_version=active_settings.policy_version)
    )
    app.state.logger = logger

    @app.middleware("http")
    async def request_logging_middleware(
        request: Request,
        call_next: Callable[[Request], Awaitable[Response]],
    ) -> Response:
        """Propaga X-Request-Id y registra latencia en JSON sin headers ni cuerpo."""
        request_id = request.headers.get(REQUEST_ID_HEADER) or str(uuid4())
        started = time.perf_counter()
        response = await call_next(request)
        latency_ms = round((time.perf_counter() - started) * 1000.0, 2)
        response.headers[REQUEST_ID_HEADER] = request_id

        app_logger: logging.Logger = request.app.state.logger
        app_logger.info(
            "http_request_completed",
            extra={
                "extra_fields": {
                    "requestId": request_id,
                    "method": request.method,
                    "path": request.url.path,
                    "statusCode": response.status_code,
                    "latencyMs": latency_ms,
                }
            },
        )
        return response

    app.include_router(health_router)
    return app
