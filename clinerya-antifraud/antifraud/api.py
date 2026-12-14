"""FastAPI application for internal PRE_QR assessments."""

import hmac
import logging
import os
from datetime import datetime, timezone

from fastapi import Depends, FastAPI, HTTPException, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse, PlainTextResponse
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer

from antifraud.models import PreQrRequest, PreQrResponse
from antifraud.metrics import elapsed, record_error, record_evaluation, record_pre_qr_latency, render_prometheus, start_timer
from antifraud.rules import assess_pre


class JsonEventFormatter(logging.Formatter):
    """Emit only safe, fixed event fields; never serialize request data."""

    def format(self, record: logging.LogRecord) -> str:
        import json

        return json.dumps({
            "timestamp": datetime.now(timezone.utc).isoformat(),
            "level": record.levelname,
            "event": getattr(record, "safe_event", "service_event"),
        }, separators=(",", ":"))


logger = logging.getLogger("antifraud")
if not any(isinstance(handler.formatter, JsonEventFormatter) for handler in logger.handlers):
    json_handler = logging.StreamHandler()
    json_handler.setFormatter(JsonEventFormatter())
    logger.addHandler(json_handler)
    logger.setLevel(logging.INFO)
security = HTTPBearer(auto_error=False)


def create_app(current_token: str | None = None, previous_token: str | None = None) -> FastAPI:
    """Create app; service token is mandatory and accepts one rotation overlap."""
    active = current_token if current_token is not None else os.getenv("ANTIFRAUD_SERVICE_TOKEN", "")
    previous = previous_token if previous_token is not None else os.getenv("ANTIFRAUD_SERVICE_TOKEN_PREVIOUS", "")
    if not active:
        raise RuntimeError("ANTIFRAUD_SERVICE_TOKEN must be configured")
    accepted = tuple(token for token in (active, previous) if token)
    app = FastAPI(title="Clinerya Antifraud", docs_url=None, redoc_url=None, openapi_url=None)

    @app.exception_handler(RequestValidationError)
    async def invalid_request(_request: Request, _error: RequestValidationError) -> JSONResponse:
        record_error("invalid_api_request")
        return JSONResponse(status_code=422, content={"detail": "Invalid request"})

    async def require_service_token(
        credentials: HTTPAuthorizationCredentials | None = Depends(security),
    ) -> None:
        supplied = credentials.credentials if credentials else ""
        if not any(hmac.compare_digest(supplied, candidate) for candidate in accepted):
            raise HTTPException(status_code=401, detail="Unauthorized")

    @app.get("/health/live")
    async def live() -> dict[str, str]:
        return {"status": "UP"}

    @app.get("/health/ready")
    async def ready() -> dict[str, str]:
        # PRE_QR runs synchronously and does not depend on RabbitMQ.
        return {"status": "UP"}

    @app.get("/internal/metrics", dependencies=[Depends(require_service_token)])
    async def metrics() -> PlainTextResponse:
        return PlainTextResponse(render_prometheus(), media_type="text/plain; version=0.0.4; charset=utf-8")

    @app.post(
        "/internal/v1/assessments/pre-qr",
        response_model=PreQrResponse,
        dependencies=[Depends(require_service_token)],
    )
    async def pre_qr(payload: PreQrRequest) -> PreQrResponse:
        started = start_timer()
        response = assess_pre(payload)
        record_pre_qr_latency(elapsed(started))
        record_evaluation("PRE_QR", response.decision)
        logger.info("assessment completed", extra={"safe_event": "pre_qr_assessment_completed"})
        return response

    return app


