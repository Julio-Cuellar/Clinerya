-- CLINYA-3 DP2-A: auditoria e deduplicacion de acciones del personal en pagos digitales.
CREATE TABLE payments.payment_staff_actions (
    id UUID PRIMARY KEY,
    clinic_id UUID NOT NULL,
    intent_id UUID NOT NULL REFERENCES payments.payment_intents(id) ON DELETE CASCADE,
    kind VARCHAR(32) NOT NULL,
    idempotency_key VARCHAR(64) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    actor_user_id UUID NOT NULL,
    note TEXT,
    confirmed_amount_cents BIGINT,
    risk_acknowledged BOOLEAN NOT NULL DEFAULT FALSE,
    status VARCHAR(16) NOT NULL,
    outcome_code VARCHAR(100),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_payment_staff_actions_kind CHECK (kind IN
        ('RESEND_QR','REISSUE_QR','REISSUE_AFTER_UNKNOWN','CASE_RESOLVE','CASE_DISPOSITION','CASE_CLOSE_UNPAID')),
    CONSTRAINT ck_payment_staff_actions_status CHECK (status IN ('REQUESTED','COMPLETED','REJECTED')),
    CONSTRAINT ck_payment_staff_actions_idempotency_key CHECK (idempotency_key ~ '^[A-Za-z0-9_-]{1,64}$'),
    CONSTRAINT ck_payment_staff_actions_request_hash CHECK (request_hash ~ '^[A-Fa-f0-9]{64}$'),
    CONSTRAINT ck_payment_staff_actions_note_length CHECK (note IS NULL OR char_length(note) <= 500),
    CONSTRAINT ck_payment_staff_actions_amount CHECK (confirmed_amount_cents IS NULL OR confirmed_amount_cents > 0)
);
COMMENT ON TABLE payments.payment_staff_actions IS 'Bitacora de acciones del personal sobre pagos digitales; sin datos personales libres.';
COMMENT ON COLUMN payments.payment_staff_actions.confirmed_amount_cents IS 'Importe confirmado por el personal en centavos enteros.';
COMMENT ON COLUMN payments.payment_staff_actions.created_at IS 'Instante de solicitud en UTC.';
COMMENT ON COLUMN payments.payment_staff_actions.updated_at IS 'Instante de ultima actualizacion en UTC.';
CREATE UNIQUE INDEX ux_payment_staff_actions_clinic_key
    ON payments.payment_staff_actions (clinic_id, idempotency_key);
CREATE UNIQUE INDEX ux_payment_staff_actions_active_reissue
    ON payments.payment_staff_actions (intent_id)
    WHERE status='REQUESTED' AND kind IN ('REISSUE_QR','REISSUE_AFTER_UNKNOWN');
CREATE INDEX idx_payment_staff_actions_clinic_kind_created
    ON payments.payment_staff_actions (clinic_id, kind, created_at);
CREATE INDEX idx_payment_staff_actions_intent_kind_created
    ON payments.payment_staff_actions (intent_id, kind, created_at);
