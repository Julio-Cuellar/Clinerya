-- Los tickets existentes no guardaban si el cobro acreditó ingresos o anticipos.
-- Se conservan como fully_paid para mantener el valor predeterminado previo del servicio;
-- al anularlos históricamente, la contra-póliza revertirá INGRESOS_SERVICIOS.
ALTER TABLE cash.cash_tickets
    ADD COLUMN fully_paid boolean NOT NULL DEFAULT TRUE;

COMMENT ON COLUMN cash.cash_tickets.fully_paid IS
    'Indica si al cobrar se acreditó INGRESOS_SERVICIOS; tickets históricos sin dato se asumen fully_paid.';
