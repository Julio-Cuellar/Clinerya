CREATE TABLE cash.cash_codi_qr_intents (
    id UUID PRIMARY KEY,
    clinic_id UUID NOT NULL,
    ticket_id UUID NOT NULL REFERENCES cash.cash_tickets(id),
    staff_id UUID NOT NULL,
    bank_account_id UUID NOT NULL,
    amount NUMERIC(12, 2) NOT NULL CHECK (amount > 0),
    pey_qr_id VARCHAR(160) NOT NULL,
    qr_string TEXT NOT NULL,
    qr_image_base64 TEXT,
    status VARCHAR(24) NOT NULL CHECK (status IN ('ISSUED', 'PAID', 'REVIEW_REQUIRED', 'EXPIRED')),
    transaction_id VARCHAR(160),
    transaction_ids TEXT,
    review_reason VARCHAR(500),
    paid_at TIMESTAMP WITHOUT TIME ZONE,
    expires_at TIMESTAMP WITHOUT TIME ZONE NOT NULL,
    created_at TIMESTAMP WITHOUT TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITHOUT TIME ZONE NOT NULL,
    CONSTRAINT uq_cash_codi_qr_intents_clinic_ticket UNIQUE (clinic_id, ticket_id),
    CONSTRAINT uq_cash_codi_qr_intents_pey_qr UNIQUE (pey_qr_id)
);

CREATE INDEX idx_cash_codi_qr_intents_status_expiration
    ON cash.cash_codi_qr_intents (clinic_id, status, expires_at);
