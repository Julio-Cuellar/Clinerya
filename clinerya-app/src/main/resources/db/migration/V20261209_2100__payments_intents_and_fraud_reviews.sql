-- CLINYA-58 (B4) · M2 del modulo de pagos: intents de cobro CoDi y evaluaciones antifraude.
-- Propietario: modulo payments (esquema payments). Sin llaves foraneas hacia otros modulos
-- (regla 1.6): clinic_id, doctor_staff_id, appointment_request_id, hold_id y patient_id son
-- ids de correlacion; doctor_staff_id atribuye la venta al doctor sin una FK al modulo propietario.
-- Montos en centavos (BIGINT), moneda MXN (contratos antifraude v1.0, CLINYA-51).

CREATE SCHEMA IF NOT EXISTS payments;

-- Un intent es un intento de cobro CoDi (push o QR) del anticipo de una solicitud de cita.
-- Un reintento (reissue) es una fila nueva con attempt_number + 1.
CREATE TABLE payments.payment_intents (
    id                      UUID PRIMARY KEY,
    clinic_id               UUID         NOT NULL,
    doctor_staff_id         UUID         NOT NULL,
    appointment_request_id  UUID         NOT NULL,
    hold_id                 UUID,
    patient_id              UUID         NOT NULL,
    patient_hmac            CHAR(64)     NOT NULL,
    channel                 VARCHAR(10)  NOT NULL,
    status                  VARCHAR(20)  NOT NULL,
    amount_cents            BIGINT       NOT NULL,
    currency                CHAR(3)      NOT NULL DEFAULT 'MXN',
    attempt_number          INTEGER      NOT NULL DEFAULT 1,
    max_reissues            INTEGER      NOT NULL DEFAULT 0,
    pey_charge_id           VARCHAR(100),
    pey_transaction_id      VARCHAR(100),
    paid_amount_cents       BIGINT,
    paid_at                 TIMESTAMPTZ,
    expires_at              TIMESTAMPTZ,
    -- Para PRE_QR que no permite emitir, ISSUE_FAILED usa RISK_BLOCKED, RISK_REVIEW,
    -- ANTIFRAUD_TIMEOUT, ANTIFRAUD_UNAUTHORIZED o ANTIFRAUD_INVALID. Texto libre, sin CHECK.
    failure_reason          VARCHAR(100),
    created_at              TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at              TIMESTAMPTZ  NOT NULL DEFAULT now(),
    version                 BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT ck_payment_intents_channel CHECK (channel IN ('PUSH', 'QR')),
    CONSTRAINT ck_payment_intents_status CHECK (status IN (
        'ASSESSING', 'ISSUING', 'ISSUED', 'ISSUE_FAILED', 'RISK_PENDING',
        'PAID', 'REVIEW_REQUIRED', 'EXPIRED', 'CANCELLED')),
    CONSTRAINT ck_payment_intents_amount CHECK (amount_cents > 0),
    CONSTRAINT ck_payment_intents_currency CHECK (currency = 'MXN'),
    CONSTRAINT ck_payment_intents_attempt CHECK (attempt_number >= 1),
    CONSTRAINT ck_payment_intents_max_reissues CHECK (max_reissues >= 0),
    CONSTRAINT ck_payment_intents_paid_amount CHECK (paid_amount_cents IS NULL OR paid_amount_cents >= 0),
    CONSTRAINT ck_payment_intents_patient_hmac CHECK (patient_hmac ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_payment_intents_paid_has_amount CHECK (
        status <> 'PAID' OR (paid_amount_cents IS NOT NULL AND paid_at IS NOT NULL))
);

-- Un solo intento por numero de intento de cada solicitud: el listener de request.resolved (B6)
-- es idempotente ante el mismo evento entregado dos veces.
CREATE UNIQUE INDEX ux_payment_intents_request_attempt
    ON payments.payment_intents (appointment_request_id, attempt_number);

-- El cobro y la transaccion de Pey identifican a un solo intent (conciliacion del webhook, B7).
CREATE UNIQUE INDEX ux_payment_intents_pey_charge
    ON payments.payment_intents (pey_charge_id) WHERE pey_charge_id IS NOT NULL;
CREATE UNIQUE INDEX ux_payment_intents_pey_transaction
    ON payments.payment_intents (pey_transaction_id) WHERE pey_transaction_id IS NOT NULL;

-- Senales del antifraude: actividad por paciente (24 h, 7 d, 30 d) y por clinica (10 min).
CREATE INDEX idx_payment_intents_patient_created
    ON payments.payment_intents (clinic_id, patient_hmac, created_at);
CREATE INDEX idx_payment_intents_clinic_created
    ON payments.payment_intents (clinic_id, created_at);

-- Job de vencimiento (B12): intents emitidos cuyo plazo ya paso.
CREATE INDEX idx_payment_intents_issued_expiry
    ON payments.payment_intents (expires_at) WHERE status = 'ISSUED';

-- Cada evaluacion del servicio antifraude: PRE_QR (sincrona, antes de emitir) y POST_WEBHOOK
-- (asincrona, despues del pago). Es la bitacora de por que se emitio, bloqueo o pago un cobro.
CREATE TABLE payments.fraud_reviews (
    id                      UUID PRIMARY KEY,
    payment_intent_id       UUID         NOT NULL
        REFERENCES payments.payment_intents (id),
    clinic_id               UUID         NOT NULL,
    stage                   VARCHAR(20)  NOT NULL,
    request_id              UUID,
    correlation_event_id    UUID,
    decision                VARCHAR(10)  NOT NULL,
    score                   SMALLINT     NOT NULL,
    reason_codes            TEXT[]       NOT NULL DEFAULT '{}',
    policy_version          VARCHAR(20)  NOT NULL,
    schema_version          VARCHAR(10)  NOT NULL,
    evaluated_at            TIMESTAMPTZ  NOT NULL,
    recorded_at             TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_fraud_reviews_stage CHECK (stage IN ('PRE_QR', 'POST_WEBHOOK')),
    CONSTRAINT ck_fraud_reviews_decision CHECK (decision IN ('ALLOW', 'REVIEW', 'BLOCK')),
    CONSTRAINT ck_fraud_reviews_score CHECK (score BETWEEN 0 AND 100),
    -- PRE_QR se correlaciona por request_id; POST_WEBHOOK por el evento requested que la origino.
    CONSTRAINT ck_fraud_reviews_correlation CHECK (
        (stage = 'PRE_QR' AND request_id IS NOT NULL AND correlation_event_id IS NULL)
        OR (stage = 'POST_WEBHOOK' AND correlation_event_id IS NOT NULL AND request_id IS NULL))
);

-- Idempotencia: una respuesta PRE_QR por request_id y un completed POST_WEBHOOK por evento
-- requested, aunque el servicio o el broker entreguen la misma evaluacion dos veces.
CREATE UNIQUE INDEX ux_fraud_reviews_pre_qr_request
    ON payments.fraud_reviews (request_id) WHERE stage = 'PRE_QR';
CREATE UNIQUE INDEX ux_fraud_reviews_post_webhook_correlation
    ON payments.fraud_reviews (correlation_event_id) WHERE stage = 'POST_WEBHOOK';

CREATE INDEX idx_fraud_reviews_intent
    ON payments.fraud_reviews (payment_intent_id, evaluated_at);
