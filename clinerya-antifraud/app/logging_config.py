"""Bitácora estructurada en JSON sin PII ni secretos.

Emite un objeto JSON por línea y aplica sanitización defensiva para impedir que
tokens, secretos, correos o teléfonos lleguen a los logs del contenedor (IT-08).
"""

from __future__ import annotations

import json
import logging
import re
from datetime import datetime, timezone
from typing import Any, Mapping

REDACTED_VALUE = "[REDACTED]"

SENSITIVE_KEYS = frozenset(
    {
        "authorization",
        "x-service-token",
        "x_service_token",
        "servicetoken",
        "service_token",
        "token",
        "secret",
        "apikey",
        "api_key",
        "password",
        "phone",
        "phonenumber",
        "phone_number",
        "email",
        "patientname",
        "patient_name",
        "fullname",
        "full_name",
        "name",
        "curp",
        "rfc",
        "address",
    }
)

_EMAIL_RE = re.compile(r"[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}")
_BEARER_RE = re.compile(r"(?i)\bBearer\s+[A-Za-z0-9._\-+/=]+")
_PHONE_RE = re.compile(r"(?<!\w)(?:\+?52[\s\-]?)?\d{10}(?!\w)")


def _normalize_key(key: str) -> str:
    """Normaliza el nombre de una clave para compararla contra la lista sensible."""
    return key.strip().lower().replace("-", "_")


def sanitize_text(text: str) -> str:
    """Enmascara patrones de PII o credenciales en mensajes de texto libre."""
    masked = _EMAIL_RE.sub(REDACTED_VALUE, text)
    masked = _BEARER_RE.sub(f"Bearer {REDACTED_VALUE}", masked)
    masked = _PHONE_RE.sub(REDACTED_VALUE, masked)
    return masked


def sanitize_value(value: Any) -> Any:
    """Sanitiza recursivamente diccionarios, listas y cadenas antes de loguear."""
    if isinstance(value, Mapping):
        sanitized: dict[str, Any] = {}
        for k, v in value.items():
            key_str = str(k)
            if _normalize_key(key_str) in SENSITIVE_KEYS:
                sanitized[key_str] = REDACTED_VALUE
            else:
                sanitized[key_str] = sanitize_value(v)
        return sanitized
    if isinstance(value, list):
        return [sanitize_value(item) for item in value]
    if isinstance(value, str):
        return sanitize_text(value)
    return value


class JsonNoPiiFormatter(logging.Formatter):
    """Formateador JSON de una línea con sanitización obligatoria de PII y secretos."""

    def format(self, record: logging.LogRecord) -> str:
        """Convierte un ``LogRecord`` en una cadena JSON sanitizada."""
        payload: dict[str, Any] = {
            "timestamp": datetime.fromtimestamp(record.created, tz=timezone.utc)
            .isoformat()
            .replace("+00:00", "Z"),
            "level": record.levelname,
            "logger": record.name,
            "message": sanitize_text(record.getMessage()),
        }

        extra_fields = getattr(record, "extra_fields", None)
        if isinstance(extra_fields, Mapping):
            payload.update(sanitize_value(extra_fields))

        if record.exc_info:
            payload["exception"] = sanitize_text(self.formatException(record.exc_info))

        return json.dumps(payload, ensure_ascii=False, separators=(",", ":"))


def configure_logging(level: str = "INFO") -> logging.Logger:
    """Configura el logger principal del servicio en formato JSON sin PII."""
    logger = logging.getLogger("clinerya.antifraud")
    logger.setLevel(getattr(logging, level.upper(), logging.INFO))
    logger.propagate = False

    if not logger.handlers:
        handler = logging.StreamHandler()
        handler.setFormatter(JsonNoPiiFormatter())
        logger.addHandler(handler)
    else:
        for handler in logger.handlers:
            handler.setFormatter(JsonNoPiiFormatter())

    return logger
