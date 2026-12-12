"""Configuración tipada del servicio Antifraude.

Lee variables de entorno con prefijo ``ANTIFRAUD_`` y falla al arrancar si no
existe ``ANTIFRAUD_SERVICE_TOKEN``. El servicio es stateless: no recibe llaves
de Pey, secreto HMAC de pacientes ni credenciales de base de datos.
"""

from __future__ import annotations

from typing import Optional

from pydantic import Field, field_validator
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    """Parámetros de configuración cargados desde variables de entorno."""

    model_config = SettingsConfigDict(
        env_prefix="ANTIFRAUD_",
        extra="ignore",
        case_sensitive=False,
    )

    service_token: str = Field(
        ...,
        description=(
            "Token interno obligatorio (header X-Service-Token) para autenticar "
            "llamadas desde clinerya-payments."
        ),
    )
    service_token_previous: Optional[str] = Field(
        default=None,
        description=(
            "Token anterior opcional vigente durante ventanas de rotación sin caída."
        ),
    )
    policy_version: str = Field(
        default="v1.0.0",
        description="Versión de la política de reglas antifraude activa.",
    )
    log_level: str = Field(
        default="INFO",
        description="Nivel de bitácora estructurada en JSON (DEBUG, INFO, WARNING, ERROR).",
    )

    @field_validator("service_token")
    @classmethod
    def _validate_service_token_not_blank(cls, value: str) -> str:
        """Exige un token no vacío para evitar arrancar sin autenticación."""
        stripped = value.strip()
        if not stripped:
            raise ValueError("ANTIFRAUD_SERVICE_TOKEN must not be empty")
        return stripped

    @field_validator("service_token_previous")
    @classmethod
    def _normalize_previous_token(cls, value: Optional[str]) -> Optional[str]:
        """Normaliza cadenas vacías a None para desactivar el token previo."""
        if value is None:
            return None
        stripped = value.strip()
        return stripped if stripped else None

    @field_validator("log_level")
    @classmethod
    def _normalize_log_level(cls, value: str) -> str:
        """Normaliza y valida el nivel de logging configurado."""
        normalized = value.strip().upper()
        allowed = {"DEBUG", "INFO", "WARNING", "ERROR", "CRITICAL"}
        if normalized not in allowed:
            raise ValueError(f"Unsupported log level: {value}")
        return normalized
