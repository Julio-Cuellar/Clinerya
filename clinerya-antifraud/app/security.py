"""Autenticación interna por token compartido con rotación sin caída.

Usa ``hmac.compare_digest`` para comparar el header ``X-Service-Token`` en
tiempo constante contra el token vigente y, si está configurado, contra el
token previo durante una ventana de rotación.
"""

from __future__ import annotations

import hmac
from typing import Optional

from fastapi import Header, HTTPException, Request, status

SERVICE_TOKEN_HEADER = "X-Service-Token"


def is_valid_service_token(
    provided_token: Optional[str],
    current_token: str,
    previous_token: Optional[str] = None,
) -> bool:
    """Verifica el token en tiempo constante soportando rotación.

    Evalúa tanto el token vigente como el anterior (si existe) sin cortar por
    cortocircuito para reducir filtraciones de tiempo.
    """
    if not provided_token:
        return False

    matches_current = hmac.compare_digest(provided_token, current_token)
    matches_previous = (
        hmac.compare_digest(provided_token, previous_token)
        if previous_token is not None
        else False
    )
    return matches_current or matches_previous


def require_service_token(
    request: Request,
    x_service_token: Optional[str] = Header(
        default=None,
        alias=SERVICE_TOKEN_HEADER,
        description="Token interno compartido entre Payments y Antifraude.",
    ),
) -> None:
    """Dependencia FastAPI que rechaza con HTTP 401 si el token es inválido."""
    settings = request.app.state.settings
    if not is_valid_service_token(
        provided_token=x_service_token,
        current_token=settings.service_token,
        previous_token=settings.service_token_previous,
    ):
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Invalid or missing service token",
        )
