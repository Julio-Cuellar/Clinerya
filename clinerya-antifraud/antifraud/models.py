"""Strict Pydantic models for the frozen antifraud v1.0 contract."""

from datetime import datetime
from typing import Literal
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field, StrictBool, StrictInt, StrictStr, model_validator


class ContractModel(BaseModel):
    model_config = ConfigDict(extra="forbid")

    @model_validator(mode="after")
    def require_utc_offset_for_instants(self):
        for value in self.__dict__.values():
            if isinstance(value, datetime) and value.utcoffset() is None:
                raise ValueError("date-time fields must include a UTC offset")
        return self


PreReasonCode = Literal[
    "AMOUNT_MISMATCH_PRE_QR", "MAX_REISSUES_EXCEEDED", "EXCESSIVE_UNPAID_INTENTS_24H",
    "EXCESSIVE_EXPIRED_HOLDS_7D", "CLINIC_VELOCITY_SPIKE", "AMOUNT_OUTLIER_HIGH",
    "NEW_PATIENT_HIGH_AMOUNT",
]
PostReasonCode = Literal[
    "POST_AMOUNT_MISMATCH", "DUPLICATE_PAYMENT_WEBHOOK", "LATE_PAYMENT_AFTER_EXPIRY",
    "HOLD_EXPIRED_AT_PAYMENT", "HIGH_PATIENT_PAYMENT_FREQ_24H",
]


class PreSignals(ContractModel):
    patientUnpaidIntents24h: StrictInt = Field(ge=0)
    patientExpiredHolds7d: StrictInt = Field(ge=0)
    patientPaidIntents30d: StrictInt = Field(ge=0)
    clinicActiveIntents10m: StrictInt = Field(ge=0)
    clinicAvgDepositCents: StrictInt = Field(ge=0)
    isNewPatient: StrictBool


class PreQrRequest(ContractModel):
    schemaVersion: Literal["1.0"]
    requestId: UUID
    stage: Literal["PRE_QR"]
    clinicId: UUID
    paymentIntentId: UUID
    channel: Literal["PUSH", "QR"]
    amountCents: StrictInt
    expectedAmountCents: StrictInt = Field(ge=1)
    currency: Literal["MXN"]
    attemptNumber: StrictInt = Field(ge=1)
    maxReissues: StrictInt = Field(ge=0)
    patientHmac: StrictStr = Field(pattern=r"^[0-9a-f]{64}$")
    signals: PreSignals
    requestedAt: datetime


class PreQrResponse(ContractModel):
    schemaVersion: Literal["1.0"] = "1.0"
    assessmentId: UUID
    requestId: UUID
    paymentIntentId: UUID
    stage: Literal["PRE_QR"] = "PRE_QR"
    decision: Literal["ALLOW", "REVIEW", "BLOCK"]
    score: StrictInt = Field(ge=0, le=100)
    policyVersion: Literal["v1.0.0"] = "v1.0.0"
    reasonCodes: list[PreReasonCode]
    evaluatedAt: datetime


class PostSignals(ContractModel):
    previousWebhooksForIntent: StrictInt = Field(ge=0)
    patientPaidIntents24h: StrictInt = Field(ge=0)
    clinicAvgDepositCents: StrictInt = Field(ge=0)


class AssessmentRequested(ContractModel):
    schemaVersion: Literal["1.0"]
    eventId: UUID
    occurredAt: datetime
    stage: Literal["POST_WEBHOOK"]
    clinicId: UUID
    paymentIntentId: UUID
    peyTransactionId: StrictStr = Field(min_length=1)
    webhookId: StrictStr = Field(min_length=1)
    channel: Literal["PUSH", "QR"]
    expectedAmountCents: StrictInt = Field(ge=1)
    paidAmountCents: StrictInt = Field(ge=0)
    currency: Literal["MXN"]
    intentStatusAtWebhook: Literal["ISSUED", "RISK_PENDING", "PAID", "EXPIRED", "CANCELLED"]
    intentExpiresAt: datetime
    paidAt: datetime
    holdStillValid: StrictBool
    patientHmac: StrictStr = Field(pattern=r"^[0-9a-f]{64}$")
    signals: PostSignals


class AssessmentCompleted(ContractModel):
    schemaVersion: Literal["1.0"] = "1.0"
    eventId: UUID
    correlationEventId: UUID
    paymentIntentId: UUID
    clinicId: UUID
    stage: Literal["POST_WEBHOOK"] = "POST_WEBHOOK"
    decision: Literal["ALLOW", "REVIEW", "BLOCK"]
    score: StrictInt = Field(ge=0, le=100)
    policyVersion: Literal["v1.0.0"] = "v1.0.0"
    reasonCodes: list[PostReasonCode]
    evaluatedAt: datetime

