-- Bandeja de salida de Billing: el evento se guarda en la misma transaccion que el cambio de plan
-- o de factura y un despachador lo publica a RabbitMQ despues (entrega al menos una vez).
CREATE TABLE billing.event_outbox (
    id              UUID PRIMARY KEY,
    routing_key     VARCHAR(100) NOT NULL,
    payload         JSONB NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    attempts        INTEGER NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_error      VARCHAR(500),
    published_at    TIMESTAMPTZ,
    dead_at         TIMESTAMPTZ
);

CREATE INDEX idx_billing_event_outbox_due
    ON billing.event_outbox (next_attempt_at, created_at)
    WHERE published_at IS NULL AND dead_at IS NULL;

CREATE INDEX idx_billing_event_outbox_published
    ON billing.event_outbox (published_at)
    WHERE published_at IS NOT NULL;
