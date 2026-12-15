-- Permite cargos manuales pendientes creados desde consulta sin turno de caja.
-- Deben permanecer activos y sin liquidar hasta que Caja registre su cobro.
ALTER TABLE cash.cash_tickets
    DROP CONSTRAINT IF EXISTS ck_cash_ticket_session_source;

ALTER TABLE cash.cash_tickets
    ADD CONSTRAINT ck_cash_ticket_session_source CHECK (
        (source = 'MANUAL' AND (
            cash_session_id IS NOT NULL
            OR (cash_session_id IS NULL AND status = 'ACTIVE' AND fully_paid = false)
        ))
        OR (source = 'PEY' AND cash_session_id IS NULL)
    );

DROP INDEX IF EXISTS cash.idx_cash_tickets_pending_by_clinic;

CREATE INDEX idx_cash_tickets_pending_by_clinic
    ON cash.cash_tickets (clinic_id, created_at)
    WHERE source = 'MANUAL' AND cash_session_id IS NULL AND status = 'ACTIVE' AND fully_paid = false;
