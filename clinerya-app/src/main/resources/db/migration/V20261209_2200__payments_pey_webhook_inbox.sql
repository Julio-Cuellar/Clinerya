-- CLINYA-60 (B7) · M3 del modulo de pagos: bandeja de entrada del webhook publico de Pey.
-- Propietario: modulo payments. Sin llaves foraneas (regla 1.6).
-- Se guarda el cuerpo crudo tal cual llego y solo los campos minimos que se leen de el.
-- Idempotencia:
--   * webhook_id (PK): un reintento de Pey con el mismo webhook-id no se guarda dos veces.
--   * (transaction_id, event_type) unico entre las filas que no son DUPLICATE: una segunda
--     notificacion de la misma transaccion con otro webhook-id se guarda como DUPLICATE
--     (duplicate_of apunta a la original) para que B14 abra el caso.
CREATE TABLE payments.pey_webhook_inbox (
    webhook_id          VARCHAR(100) PRIMARY KEY,
    webhook_timestamp   TIMESTAMPTZ  NOT NULL,
    event_type          VARCHAR(100),
    transaction_id      VARCHAR(100),
    charge_id           VARCHAR(100),
    paid_amount_cents   BIGINT,
    raw_body            TEXT         NOT NULL,
    status              VARCHAR(20)  NOT NULL,
    duplicate_of        VARCHAR(100),
    received_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    processed_at        TIMESTAMPTZ,
    attempts            INTEGER      NOT NULL DEFAULT 0,
    last_error          VARCHAR(500),
    CONSTRAINT ck_pey_webhook_inbox_status CHECK (status IN (
        'RECEIVED', 'UNPARSEABLE', 'DUPLICATE', 'PROCESSED', 'FAILED')),
    CONSTRAINT ck_pey_webhook_inbox_paid_amount CHECK (paid_amount_cents IS NULL OR paid_amount_cents >= 0),
    CONSTRAINT ck_pey_webhook_inbox_parsed CHECK (
        status IN ('UNPARSEABLE') OR (transaction_id IS NOT NULL AND event_type IS NOT NULL))
);

CREATE UNIQUE INDEX ux_pey_webhook_inbox_transaction
    ON payments.pey_webhook_inbox (transaction_id, event_type)
    WHERE transaction_id IS NOT NULL AND status <> 'DUPLICATE';

-- Lo que el despachador (B8) tiene pendiente, en orden de llegada.
CREATE INDEX idx_pey_webhook_inbox_pending
    ON payments.pey_webhook_inbox (received_at)
    WHERE status = 'RECEIVED';
