"""Modelos Pydantic v2 estrictos para el contrato congelado v1.0 de Antifraude.

Refleja de forma exacta los cuatro JSON Schema de ``docs/contracts/antifraud/schemas/``:
- Todo en ``camelCase`` en el cable (``populate_by_name=False``).
- ``extra="forbid"`` para rechazar cualquier campo adicional o desconocido.
- Montos en centavos enteros (``StrictInt``), UUIDs y marcas de tiempo ISO-8601.
- Rechazo explícito de ``schemaVersion`` desconocida o con versión mayor incompatible (HTTP 422).
"""

from __future__ import annotations

from datetime import datetime
from enum import Enum
from typing import List, Literal
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field, StrictBool, StrictInt, field_validator
from pydantic.alias_generators import to_camel

SUPPORTED_SCHEMA_VERSION = "1.0"
POLICY_VERSION_V1 = "v1.0.0"
PATIENT_HMAC_PATTERN = r"^[0-9a-f]{64}$"


class StrictCamelModel(BaseModel):
    """Base estricta en ``camelCase`` que prohíbe campos extra y claves ``snake_case``."""

    model_config = ConfigDict(
        alias_generator=to_camel,
        populate_by_name=False,
        extra="forbid",
    )


class PaymentChannel(str, Enum):
    """Canales de cobro CoDi soportados en el contrato v1.0."""

    PUSH = "PUSH"
    QR = "QR"


class AssessmentStage(str, Enum):
    """Etapas de evaluación de riesgo del flujo de pagos."""

    PRE_QR = "PRE_QR"
    POST_WEBHOOK = "POST_WEBHOOK"


class AssessmentDecision(str, Enum):
    """Decisiones posibles del motor de reglas antifraude."""

    ALLOW = "ALLOW"
    REVIEW = "REVIEW"
    BLOCK = "BLOCK"


class IntentStatusAtWebhook(str, Enum):
    """Estados válidos del intento de pago al recibir un webhook de Pey."""

    ISSUED = "ISSUED"
    RISK_PENDING = "RISK_PENDING"
    PAID = "PAID"
    EXPIRED = "EXPIRED"
    CANCELLED = "CANCELLED"


class PreQrReasonCode(str, Enum):
    """Códigos de razón de la etapa ``PRE_QR`` (política v1.0.0)."""

    AMOUNT_MISMATCH_PRE_QR = "AMOUNT_MISMATCH_PRE_QR"
    MAX_REISSUES_EXCEEDED = "MAX_REISSUES_EXCEEDED"
    EXCESSIVE_UNPAID_INTENTS_24H = "EXCESSIVE_UNPAID_INTENTS_24H"
    EXCESSIVE_EXPIRED_HOLDS_7D = "EXCESSIVE_EXPIRED_HOLDS_7D"
    CLINIC_VELOCITY_SPIKE = "CLINIC_VELOCITY_SPIKE"
    AMOUNT_OUTLIER_HIGH = "AMOUNT_OUTLIER_HIGH"
    NEW_PATIENT_HIGH_AMOUNT = "NEW_PATIENT_HIGH_AMOUNT"


class PostWebhookReasonCode(str, Enum):
    """Códigos de razón de la etapa ``POST_WEBHOOK`` (política v1.0.0)."""

    POST_AMOUNT_MISMATCH = "POST_AMOUNT_MISMATCH"
    DUPLICATE_PAYMENT_WEBHOOK = "DUPLICATE_PAYMENT_WEBHOOK"
    LATE_PAYMENT_AFTER_EXPIRY = "LATE_PAYMENT_AFTER_EXPIRY"
    HOLD_EXPIRED_AT_PAYMENT = "HOLD_EXPIRED_AT_PAYMENT"
    HIGH_PATIENT_PAYMENT_FREQ_24H = "HIGH_PATIENT_PAYMENT_FREQ_24H"


def _validate_schema_version_v1(value: str) -> str:
    """Valida que ``schemaVersion`` corresponda exactamente a la versión congelada ``1.0``."""
    parts = value.split(".")
    if len(parts) != 2 or not all(part.isdigit() for part in parts):
        raise ValueError(f"Malformed schemaVersion '{value}'; expected '1.0'")
    major = int(parts[0])
    if major != 1:
        raise ValueError(
            f"Unsupported major schemaVersion '{value}'; this service supports '1.0'"
        )
    if value != SUPPORTED_SCHEMA_VERSION:
        raise ValueError(
            f"Unsupported schemaVersion '{value}'; frozen contract requires '1.0'"
        )
    return value


def _ensure_unique_reason_codes(values: List[Enum]) -> List[Enum]:
    """Asegura ``uniqueItems: true`` en ``reasonCodes`` tal como exige el JSON Schema."""
    if len(values) != len(set(values)):
        raise ValueError("reasonCodes must not contain duplicate items")
    return values


class PreQrSignals(StrictCamelModel):
    """Señales operativas agregadas para evaluación síncrona ``PRE_QR``."""

    patient_unpaid_intents_24h: StrictInt = Field(
        ...,
        alias="patientUnpaidIntents24h",
        ge=0,
        description="Intentos no pagados del paciente en las últimas 24 horas.",
    )
    patient_expired_holds_7d: StrictInt = Field(
        ...,
        alias="patientExpiredHolds7d",
        ge=0,
        description="Apartados expirados del paciente en los últimos 7 días.",
    )
    patient_paid_intents_30d: StrictInt = Field(
        ...,
        alias="patientPaidIntents30d",
        ge=0,
        description="Intentos pagados del paciente en los últimos 30 días.",
    )
    clinic_active_intents_10m: StrictInt = Field(
        ...,
        alias="clinicActiveIntents10m",
        ge=0,
        description="Intentos activos de la clínica en los últimos 10 minutos.",
    )
    clinic_avg_deposit_cents: StrictInt = Field(
        ...,
        alias="clinicAvgDepositCents",
        ge=0,
        description="Anticipo promedio histórico de la clínica en centavos enteros.",
    )
    is_new_patient: StrictBool = Field(
        ...,
        alias="isNewPatient",
        description="Indica si el paciente no tiene historial previo en la clínica.",
    )


class PreQrAssessmentRequest(StrictCamelModel):
    """Petición de ``POST /internal/v1/assessments/pre-qr`` (contrato J-R9)."""

    schema_version: str = Field(..., description="Versión del contrato congelado ('1.0').")
    request_id: UUID = Field(..., description="Identificador único de la petición.")
    stage: Literal[AssessmentStage.PRE_QR] = Field(..., description="Etapa fija 'PRE_QR'.")
    clinic_id: UUID = Field(..., description="Identificador UUID de la clínica.")
    payment_intent_id: UUID = Field(..., description="Identificador UUID del intento de pago.")
    channel: PaymentChannel = Field(..., description="Canal CoDi: PUSH o QR.")
    amount_cents: StrictInt = Field(..., description="Monto solicitado en centavos enteros.")
    expected_amount_cents: StrictInt = Field(
        ...,
        ge=1,
        description="Monto esperado calculado por servidor en centavos enteros (>= 1).",
    )
    currency: Literal["MXN"] = Field(..., description="Moneda fija 'MXN'.")
    attempt_number: StrictInt = Field(
        ...,
        ge=1,
        description="Número de intento dentro de la cadena (1 en la raíz).",
    )
    max_reissues: StrictInt = Field(
        ...,
        ge=0,
        description="Máximo de reemisiones permitidas por política de la clínica.",
    )
    patient_hmac: str = Field(
        ...,
        pattern=PATIENT_HMAC_PATTERN,
        description="HMAC-SHA256 hexadecimal (64 chars) de 'clinicId:patientId'.",
    )
    signals: PreQrSignals = Field(..., description="Señales agregadas sin PII.")
    requested_at: datetime = Field(..., description="Marca de tiempo UTC de la solicitud.")

    @field_validator("schema_version")
    @classmethod
    def _check_schema_version(cls, value: str) -> str:
        return _validate_schema_version_v1(value)


class PreQrAssessmentResponse(StrictCamelModel):
    """Respuesta de ``POST /internal/v1/assessments/pre-qr`` (contrato J-R9)."""

    schema_version: str = Field(..., description="Versión del contrato congelado ('1.0').")
    assessment_id: UUID = Field(
        ...,
        description="UUIDv5 determinista derivado de requestId.",
    )
    request_id: UUID = Field(..., description="UUID de la petición evaluada.")
    payment_intent_id: UUID = Field(..., description="UUID del intento de pago.")
    stage: Literal[AssessmentStage.PRE_QR] = Field(..., description="Etapa fija 'PRE_QR'.")
    decision: AssessmentDecision = Field(..., description="Decisión: ALLOW, REVIEW o BLOCK.")
    score: StrictInt = Field(..., ge=0, le=100, description="Puntaje topado entre 0 y 100.")
    policy_version: Literal["v1.0.0"] = Field(..., description="Versión de política activa.")
    reason_codes: List[PreQrReasonCode] = Field(
        ...,
        description="Lista sin duplicados de códigos de razón activados.",
    )
    evaluated_at: datetime = Field(..., description="Marca de tiempo UTC de evaluación.")

    @field_validator("schema_version")
    @classmethod
    def _check_schema_version(cls, value: str) -> str:
        return _validate_schema_version_v1(value)

    @field_validator("reason_codes")
    @classmethod
    def _check_unique_reasons(cls, values: List[PreQrReasonCode]) -> List[PreQrReasonCode]:
        _ensure_unique_reason_codes(values)
        return values


class PostWebhookSignals(StrictCamelModel):
    """Señales operativas agregadas para evaluación asíncrona ``POST_WEBHOOK``."""

    previous_webhooks_for_intent: StrictInt = Field(
        ...,
        alias="previousWebhooksForIntent",
        ge=0,
        description="Cantidad de webhooks previos recibidos para el mismo intento.",
    )
    patient_paid_intents_24h: StrictInt = Field(
        ...,
        alias="patientPaidIntents24h",
        ge=0,
        description="Cantidad de intentos pagados por el paciente en las últimas 24 horas.",
    )
    clinic_avg_deposit_cents: StrictInt = Field(
        ...,
        alias="clinicAvgDepositCents",
        ge=0,
        description="Anticipo promedio histórico de la clínica en centavos enteros.",
    )


class FraudAssessmentRequestedEvent(StrictCamelModel):
    """Evento RabbitMQ ``fraud.assessment.requested`` (contrato J-E2)."""

    schema_version: str = Field(..., description="Versión del contrato congelado ('1.0').")
    event_id: UUID = Field(..., description="UUID único del evento (clave de idempotencia).")
    occurred_at: datetime = Field(..., description="Marca de tiempo UTC de emisión.")
    stage: Literal[AssessmentStage.POST_WEBHOOK] = Field(
        ...,
        description="Etapa fija 'POST_WEBHOOK'.",
    )
    clinic_id: UUID = Field(..., description="UUID de la clínica.")
    payment_intent_id: UUID = Field(..., description="UUID del intento de pago.")
    pey_transaction_id: str = Field(..., min_length=1, description="Identificador ULID en Pey.")
    webhook_id: str = Field(..., min_length=1, description="Identificador único del webhook.")
    channel: PaymentChannel = Field(..., description="Canal CoDi: PUSH o QR.")
    expected_amount_cents: StrictInt = Field(
        ...,
        ge=1,
        description="Monto esperado del intento en centavos enteros (>= 1).",
    )
    paid_amount_cents: StrictInt = Field(
        ...,
        ge=0,
        description="Monto reportado como pagado en el webhook en centavos enteros.",
    )
    currency: Literal["MXN"] = Field(..., description="Moneda fija 'MXN'.")
    intent_status_at_webhook: IntentStatusAtWebhook = Field(
        ...,
        description="Estado del intento de pago al momento de recibir el webhook.",
    )
    intent_expires_at: datetime = Field(..., description="Vencimiento del intento en UTC.")
    paid_at: datetime = Field(..., description="Momento del pago reportado en UTC.")
    hold_still_valid: StrictBool = Field(
        ...,
        description="Indica si el apartado de agenda sigue vigente al recibir el pago.",
    )
    patient_hmac: str = Field(
        ...,
        pattern=PATIENT_HMAC_PATTERN,
        description="HMAC-SHA256 hexadecimal (64 chars) de 'clinicId:patientId'.",
    )
    signals: PostWebhookSignals = Field(..., description="Señales agregadas sin PII.")

    @field_validator("schema_version")
    @classmethod
    def _check_schema_version(cls, value: str) -> str:
        return _validate_schema_version_v1(value)


class FraudAssessmentCompletedEvent(StrictCamelModel):
    """Evento RabbitMQ ``fraud.assessment.completed`` (contrato J-E3)."""

    schema_version: str = Field(..., description="Versión del contrato congelado ('1.0').")
    event_id: UUID = Field(
        ...,
        description="UUIDv5 determinista derivado de correlationEventId.",
    )
    correlation_event_id: UUID = Field(
        ...,
        description="UUID del evento fraud.assessment.requested correlacionado.",
    )
    payment_intent_id: UUID = Field(..., description="UUID del intento de pago.")
    clinic_id: UUID = Field(..., description="UUID de la clínica.")
    stage: Literal[AssessmentStage.POST_WEBHOOK] = Field(
        ...,
        description="Etapa fija 'POST_WEBHOOK'.",
    )
    decision: AssessmentDecision = Field(..., description="Decisión: ALLOW, REVIEW o BLOCK.")
    score: StrictInt = Field(..., ge=0, le=100, description="Puntaje topado entre 0 y 100.")
    policy_version: Literal["v1.0.0"] = Field(..., description="Versión de política activa.")
    reason_codes: List[PostWebhookReasonCode] = Field(
        ...,
        description="Lista sin duplicados de códigos de razón activados.",
    )
    evaluated_at: datetime = Field(..., description="Marca de tiempo UTC de evaluación.")

    @field_validator("schema_version")
    @classmethod
    def _check_schema_version(cls, value: str) -> str:
        return _validate_schema_version_v1(value)

    @field_validator("reason_codes")
    @classmethod
    def _check_unique_reasons(
        cls,
        values: List[PostWebhookReasonCode],
    ) -> List[PostWebhookReasonCode]:
        _ensure_unique_reason_codes(values)
        return values


class HealthLiveResponse(StrictCamelModel):
    """Respuesta de ``GET /internal/v1/health/live`` (contrato J-R10)."""

    status: Literal["UP"] = Field(default="UP", description="Estado de liveness del proceso.")


class HealthReadyResponse(StrictCamelModel):
    """Respuesta de ``GET /internal/v1/health/ready`` (contrato J-R10)."""

    status: Literal["UP", "DOWN"] = Field(..., description="Estado general de readiness.")
    rabbitmq: Literal["UP", "DOWN"] = Field(
        ...,
        description="Estado de conexión del consumidor RabbitMQ.",
    )
    policy_version: str = Field(..., description="Versión de la política antifraude cargada.")
