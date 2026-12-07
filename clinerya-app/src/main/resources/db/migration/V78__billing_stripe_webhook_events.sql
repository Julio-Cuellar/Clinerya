-- Bandeja de entrada de webhooks de Stripe: un evento se procesa una sola vez.
-- El INSERT ... ON CONFLICT DO NOTHING de la aplicacion decide si el evento es nuevo.
CREATE TABLE billing.stripe_webhook_events (
    event_id        VARCHAR(100) PRIMARY KEY,
    event_type      VARCHAR(100) NOT NULL,
    stripe_created  TIMESTAMPTZ  NOT NULL,
    payload         JSONB        NOT NULL,
    received_at     TIMESTAMPTZ  NOT NULL DEFAULT now()
);
