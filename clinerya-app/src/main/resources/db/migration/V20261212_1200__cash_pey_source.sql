-- CLINYA-76 / M4: distinguish manual and PEY tickets and permit system-generated PEY advances.
-- Objects: cash.cash_tickets source/source_ref and nullability checks; cash.cash_payment_lines CODI check;
--          partial unique index for PEY source_ref. No cross-module foreign keys are added.
-- Reversion: after removing PEY tickets and CODI payment lines, drop the index/checks/columns,
--            restore NOT NULL on cash_session_id/created_by_staff_id and restore the prior method check.

ALTER TABLE cash.cash_tickets
    ADD COLUMN source varchar(16) NOT NULL DEFAULT 'MANUAL',
    ADD COLUMN source_ref uuid;

ALTER TABLE cash.cash_tickets
    ALTER COLUMN cash_session_id DROP NOT NULL,
    ALTER COLUMN created_by_staff_id DROP NOT NULL,
    ADD CONSTRAINT ck_cash_ticket_source CHECK (source IN ('MANUAL', 'PEY')),
    ADD CONSTRAINT ck_cash_ticket_source_ref CHECK (
        (source = 'MANUAL' AND source_ref IS NULL) OR (source = 'PEY' AND source_ref IS NOT NULL)),
    ADD CONSTRAINT ck_cash_ticket_session_source CHECK (
        (source = 'MANUAL' AND cash_session_id IS NOT NULL) OR (source = 'PEY' AND cash_session_id IS NULL)),
    ADD CONSTRAINT ck_cash_ticket_staff_source CHECK (
        (source = 'MANUAL' AND created_by_staff_id IS NOT NULL) OR (source = 'PEY' AND created_by_staff_id IS NULL));

CREATE UNIQUE INDEX ux_cash_tickets_pey_source_ref
    ON cash.cash_tickets (source_ref)
    WHERE source = 'PEY';

ALTER TABLE cash.cash_payment_lines
    DROP CONSTRAINT IF EXISTS cash_payment_lines_method_check,
    ADD CONSTRAINT ck_cash_payment_line_method CHECK (method IN ('CASH', 'TRANSFER', 'CARD', 'CHECK', 'CODI'));

COMMENT ON COLUMN cash.cash_tickets.source IS 'Ticket origin: MANUAL or PEY.';
COMMENT ON COLUMN cash.cash_tickets.source_ref IS 'Payments intent id for PEY tickets; unique among PEY tickets.';
