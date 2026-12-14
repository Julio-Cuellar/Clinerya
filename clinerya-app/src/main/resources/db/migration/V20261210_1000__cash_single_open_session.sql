-- CLINYA-86 · Caja: una clinica no puede tener mas de un turno abierto a la vez.
-- Propietario: modulo cash.
-- La verificacion previa de CashSessionService.openSession tiene una ventana de carrera:
-- 10 aperturas simultaneas crearon 10 turnos OPEN. La garantia debe vivir en la base de datos.
--
-- Paso 1: los turnos OPEN duplicados se cierran dejando abierto el MAS ANTIGUO de cada clinica.
--   La tabla no tiene columna de notas, asi que solo se fija status y closed_at; el cierre
--   automatico queda documentado en este archivo ("cerrado automaticamente por migracion CLINYA-86").
--   Los importes de cierre (contado, esperado, diferencia) se dejan nulos a proposito: no hubo
--   conteo real de efectivo. Idempotente: sin duplicados, el UPDATE no toca ninguna fila.
UPDATE cash.cash_sessions s
   SET status = 'CLOSED',
       closed_at = now()
 WHERE s.status = 'OPEN'
   AND EXISTS (
        SELECT 1
          FROM cash.cash_sessions o
         WHERE o.clinic_id = s.clinic_id
           AND o.status = 'OPEN'
           AND (o.opened_at < s.opened_at
                OR (o.opened_at = s.opened_at AND o.id < s.id)));

-- Paso 2: indice unico parcial. Una segunda apertura concurrente falla con unique_violation
-- (SQLSTATE 23505) y SqlCashSessionRepository la traduce al error de negocio.
CREATE UNIQUE INDEX IF NOT EXISTS ux_cash_sessions_one_open_per_clinic
    ON cash.cash_sessions (clinic_id)
    WHERE status = 'OPEN';
