-- CLINYA-73 (A1) · M5 del plan CLINYA-2 v4.19: Automation espera el anticipo antes de agendar.
--
-- Objetivo: que una solicitud de cita aceptada por el medico (o una opcion propuesta elegida por el paciente)
-- pueda quedar en AWAITING_PAYMENT hasta que Payments confirme el anticipo CoDi, sin crear la cita antes.
--
-- Objetos (todos del esquema automation; sin llaves foraneas hacia otros modulos, regla 1.6):
--   * automation.appointment_requests.status: se amplia a varchar(30) (PAYMENT_BOOKING_FAILED mide 22
--     caracteres) y el CHECK admite AWAITING_PAYMENT, PAYMENT_FAILED y PAYMENT_BOOKING_FAILED.
--   * valid_until timestamptz: cota de pago (I12), instante UTC = expires_at del hold convertido con la
--     funcion de I11, sin margen. Se persiste en la TX de cada CAS de entrada a AWAITING_PAYMENT.
--   * payment_event_adopted boolean: TRUE en el mismo UPDATE de todo evento de pago que se aplica al intento
--     activo (A4/A5); vuelve a FALSE en la entrada a AWAITING_PAYMENT y en el CAS de reintento. Es el
--     predicado del barrido: payment_event_adopted = FALSE AND now > valid_until + M_barrido.
--   * active_intent_id uuid / active_attempt integer: intento de cobro vigente (id correlativo de Payments,
--     sin FK) y su numero monotonico (inicial 0).
--   * deposit_cents bigint: anticipo exigido, en centavos de MXN (> 0 cuando existe).
--   * indice parcial del barrido (E10/I12) sobre las solicitudes en AWAITING_PAYMENT sin evento adoptado.
--   * automation.consumed_events(event_id PK, created_at): inbox de los consumidores A4/A5; una sola
--     aplicacion de cada evento de pago (I6).
--
-- Reversion (manual; ninguna fila nueva existe antes de usar la funcion):
--   DROP TABLE IF EXISTS automation.consumed_events;
--   DROP INDEX IF EXISTS automation.idx_appointment_requests_payment_sweep;
--   ALTER TABLE automation.appointment_requests
--       DROP CONSTRAINT IF EXISTS ck_appointment_requests_deposit,
--       DROP CONSTRAINT IF EXISTS ck_appointment_requests_active_attempt,
--       DROP COLUMN IF EXISTS deposit_cents, DROP COLUMN IF EXISTS active_attempt,
--       DROP COLUMN IF EXISTS active_intent_id, DROP COLUMN IF EXISTS payment_event_adopted,
--       DROP COLUMN IF EXISTS valid_until;
--   (antes: mover a EXPIRED o CANCELLED las filas con los estados nuevos; despues restituir el CHECK de V60.
--    El ancho varchar(30) de status puede quedarse.)

ALTER TABLE automation.appointment_requests
    ALTER COLUMN status TYPE varchar(30);

ALTER TABLE automation.appointment_requests
    DROP CONSTRAINT IF EXISTS ck_appointment_requests_status;

ALTER TABLE automation.appointment_requests
    ADD CONSTRAINT ck_appointment_requests_status CHECK (status IN (
        'PENDING', 'OPTIONS_PROPOSED', 'BOOKED', 'REJECTED', 'DECLINED', 'EXPIRED',
        'AWAITING_PAYMENT', 'PAYMENT_FAILED', 'PAYMENT_BOOKING_FAILED'));

ALTER TABLE automation.appointment_requests
    ADD COLUMN IF NOT EXISTS valid_until timestamptz,
    ADD COLUMN IF NOT EXISTS payment_event_adopted boolean NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS active_intent_id uuid,
    ADD COLUMN IF NOT EXISTS active_attempt integer NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS deposit_cents bigint;

ALTER TABLE automation.appointment_requests
    DROP CONSTRAINT IF EXISTS ck_appointment_requests_deposit,
    DROP CONSTRAINT IF EXISTS ck_appointment_requests_active_attempt;

ALTER TABLE automation.appointment_requests
    ADD CONSTRAINT ck_appointment_requests_deposit CHECK (deposit_cents IS NULL OR deposit_cents > 0),
    ADD CONSTRAINT ck_appointment_requests_active_attempt CHECK (active_attempt >= 0);

-- Barrido de AWAITING_PAYMENT (predicado unico de I12): solo filas sin evento de pago adoptado.
CREATE INDEX IF NOT EXISTS idx_appointment_requests_payment_sweep
    ON automation.appointment_requests (valid_until)
    WHERE status = 'AWAITING_PAYMENT' AND payment_event_adopted = FALSE;

-- Inbox real de los consumidores de eventos de pago (A4/A5). Hoy no existe otra en Automation.
CREATE TABLE IF NOT EXISTS automation.consumed_events (
    event_id    uuid PRIMARY KEY,
    created_at  timestamptz NOT NULL DEFAULT now()
);
