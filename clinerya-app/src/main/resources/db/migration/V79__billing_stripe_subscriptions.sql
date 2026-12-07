-- Instantanea local de cada suscripcion de Stripe y su enlace con la clinica.
-- last_state_event_at descarta eventos fuera de orden; grace_until alimenta el vencimiento.
CREATE TABLE billing.stripe_subscriptions (
    subscription_id      VARCHAR(100) PRIMARY KEY,
    clinic_id            UUID         NOT NULL,
    customer_id          VARCHAR(100),
    plan_code            VARCHAR(20) CHECK (plan_code IN ('PLUS', 'PRO', 'MAX')),
    extra_users          INTEGER      NOT NULL DEFAULT 0 CHECK (extra_users >= 0),
    extra_storage_bytes  BIGINT       NOT NULL DEFAULT 0 CHECK (extra_storage_bytes >= 0),
    last_state_event_at  TIMESTAMPTZ,
    grace_until          TIMESTAMPTZ,
    updated_at           TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX idx_stripe_subscriptions_clinic ON billing.stripe_subscriptions (clinic_id);
