-- Estado de progreso por intento para soportar queued fuera de orden y revalidar su entrega.
CREATE TABLE automation.payment_progress (
    intent_id uuid NOT NULL,
    attempt_number integer NOT NULL CHECK (attempt_number > 0),
    request_id uuid NOT NULL,
    phase varchar(16) NOT NULL CHECK (phase IN ('QUEUED', 'ISSUED', 'FAILED', 'SUSPENDED')),
    acceptance_deadline timestamptz,
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (intent_id, attempt_number)
);

ALTER TABLE automation.outbound_messages
    ADD COLUMN IF NOT EXISTS payment_intent_id uuid,
    ADD COLUMN IF NOT EXISTS payment_attempt integer,
    ADD COLUMN IF NOT EXISTS expires_at timestamptz,
    ADD COLUMN IF NOT EXISTS queued_progress boolean NOT NULL DEFAULT false;

CREATE INDEX IF NOT EXISTS idx_outbound_messages_payment_progress
    ON automation.outbound_messages (payment_intent_id, payment_attempt)
    WHERE payment_intent_id IS NOT NULL AND status = 'PENDING';
