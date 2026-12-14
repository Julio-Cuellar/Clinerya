-- CLINYA-3 H3-A: estado durable de trabajos de emision y evidencia de respuestas 201.
-- Sin PII: el snapshot contiene ids de correlacion, HMAC, importes en centavos e instantes UTC.

ALTER TABLE payments.payment_intents DROP CONSTRAINT ck_payment_intents_status;
ALTER TABLE payments.payment_intents ADD CONSTRAINT ck_payment_intents_status CHECK (status IN (
    'QUEUED', 'ASSESSING', 'ISSUING', 'ISSUED', 'ISSUE_FAILED', 'UNKNOWN', 'RISK_PENDING',
    'PAID', 'REVIEW_REQUIRED', 'EXPIRED', 'CANCELLED', 'CLOSED'));

-- El índice único vivo ya incluye QUEUED mediante su predicado (todo salvo ISSUE_FAILED/CLOSED).
DROP INDEX IF EXISTS payments.idx_payment_intents_stuck_status;
CREATE INDEX idx_payment_intents_stuck_status
    ON payments.payment_intents (status, updated_at)
    WHERE status IN ('ASSESSING', 'ISSUING', 'UNKNOWN', 'RISK_PENDING', 'EXPIRED', 'CANCELLED');

CREATE TABLE payments.payment_issuance_jobs (
    intent_id UUID PRIMARY KEY REFERENCES payments.payment_intents(id) ON DELETE CASCADE,
    kind VARCHAR(30) NOT NULL,
    command_id UUID NOT NULL,
    clinic_id UUID NOT NULL,
    request_id UUID NOT NULL,
    hold_id UUID NOT NULL,
    doctor_staff_id UUID NOT NULL,
    attempt_number INTEGER NOT NULL,
    amount_cents BIGINT NOT NULL,
    command_valid_until TIMESTAMPTZ NOT NULL,
    acceptance_deadline TIMESTAMPTZ NOT NULL,
    channel VARCHAR(10) NOT NULL,
    max_reissues INTEGER NOT NULL,
    patient_hmac VARCHAR(64) NOT NULL,
    patient_hmac_kid VARCHAR(50) NOT NULL,
    state VARCHAR(20) NOT NULL DEFAULT 'READY',
    available_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    lease_owner VARCHAR(100),
    lease_until TIMESTAMPTZ,
    lease_generation BIGINT NOT NULL DEFAULT 0,
    call_started_at TIMESTAMPTZ,
    renewed_hold_expires_at TIMESTAMPTZ,
    qr_expires_at TIMESTAMPTZ,
    attempts INTEGER NOT NULL DEFAULT 0,
    safe_error_code VARCHAR(100),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_payment_issuance_jobs_kind CHECK (kind ~ '^[A-Z][A-Z0-9_]*$'),
    CONSTRAINT ck_payment_issuance_jobs_state CHECK (state IN ('READY', 'LEASED', 'CALL_STARTED', 'DONE', 'NEEDS_REVIEW')),
    CONSTRAINT ck_payment_issuance_jobs_amount CHECK (amount_cents > 0),
    CONSTRAINT ck_payment_issuance_jobs_attempt CHECK (attempt_number >= 1),
    CONSTRAINT ck_payment_issuance_jobs_generation CHECK (lease_generation >= 0),
    CONSTRAINT ck_payment_issuance_jobs_bounds CHECK (acceptance_deadline <= command_valid_until),
    CONSTRAINT ck_payment_issuance_jobs_lease CHECK (
        (state = 'LEASED' AND lease_owner IS NOT NULL AND lease_until IS NOT NULL)
        OR (state <> 'LEASED')),
    CONSTRAINT ck_payment_issuance_jobs_call_started CHECK (
        state <> 'CALL_STARTED' OR call_started_at IS NOT NULL)
);

CREATE INDEX idx_payment_issuance_jobs_ready
    ON payments.payment_issuance_jobs (available_at, created_at, intent_id) WHERE state = 'READY';
CREATE INDEX idx_payment_issuance_jobs_lease
    ON payments.payment_issuance_jobs (lease_until, intent_id) WHERE state = 'LEASED';
CREATE INDEX idx_payment_issuance_jobs_clinic_live
    ON payments.payment_issuance_jobs (clinic_id, state, created_at) WHERE state IN ('READY', 'LEASED', 'CALL_STARTED');

CREATE TABLE payments.payment_issuance_receipts (
    intent_id UUID PRIMARY KEY REFERENCES payments.payment_intents(id) ON DELETE CASCADE,
    charge_id VARCHAR(100) NOT NULL,
    qr_payload TEXT NOT NULL,
    qr_image_png BYTEA,
    conservative_expires_at TIMESTAMPTZ NOT NULL,
    received_at TIMESTAMPTZ NOT NULL,
    response_hash VARCHAR(128) NOT NULL,
    CONSTRAINT ck_payment_issuance_receipts_hash CHECK (response_hash ~ '^[A-Fa-f0-9]{64,128}$')
);

