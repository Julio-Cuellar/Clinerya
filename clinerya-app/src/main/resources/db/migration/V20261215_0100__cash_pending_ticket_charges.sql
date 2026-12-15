-- Los cargos creados desde consulta quedan pendientes hasta registrarse dentro de un turno.
ALTER TABLE cash.cash_tickets
    ALTER COLUMN cash_session_id DROP NOT NULL;

ALTER TABLE cash.cash_tickets
    ADD COLUMN idempotency_key varchar(128);

CREATE UNIQUE INDEX ux_cash_tickets_clinic_idempotency_key
    ON cash.cash_tickets (clinic_id, idempotency_key)
    WHERE idempotency_key IS NOT NULL;

CREATE INDEX idx_cash_tickets_pending_by_clinic
    ON cash.cash_tickets (clinic_id, created_at)
    WHERE cash_session_id IS NULL AND status = 'ACTIVE';

ALTER TABLE cash.cash_payment_lines
    DROP CONSTRAINT IF EXISTS cash_payment_lines_method_check;

ALTER TABLE cash.cash_payment_lines
    DROP CONSTRAINT IF EXISTS ck_cash_payment_lines_method;

ALTER TABLE cash.cash_payment_lines
    ADD CONSTRAINT ck_cash_payment_lines_method
        CHECK (method IN ('CASH', 'TRANSFER', 'CARD', 'CHECK', 'CODI'));
