-- Una factura pagada solo puede conceder plan una vez, aunque llegue en eventos distintos.
CREATE TABLE billing.stripe_applied_invoices (
    invoice_id  VARCHAR(100) PRIMARY KEY,
    applied_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
