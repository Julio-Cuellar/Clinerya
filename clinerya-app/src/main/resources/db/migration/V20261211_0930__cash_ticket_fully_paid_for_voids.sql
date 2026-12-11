-- Deuda conocida: los tickets históricos no guardaban si el cobro acreditó ingresos o anticipos.
-- Se asumen fully_paid para conservar el valor predeterminado previo; no se reconstruye el dato
-- por texto. Si un ticket histórico fue un anticipo, su contra-póliza revertirá INGRESOS_SERVICIOS.
ALTER TABLE cash.cash_tickets
    ADD COLUMN IF NOT EXISTS fully_paid boolean NOT NULL DEFAULT TRUE;

COMMENT ON COLUMN cash.cash_tickets.fully_paid IS
    'Indica si al cobrar se acreditó INGRESOS_SERVICIOS; tickets históricos se asumen fully_paid y podrían ser anticipos.';
