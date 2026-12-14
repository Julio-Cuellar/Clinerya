-- CLINYA-2 (M-unknown) · Estados UNKNOWN y CLOSED, un solo intent vivo por solicitud, comandos
-- consumidos y trazabilidad del evento origen. Plan v4.19, §4 y §5.
-- Propietario: modulo payments (esquema payments). Sin llaves foraneas hacia otros modulos
-- (regla 1.6): request_id y source_event_id son ids de correlacion. Sin PII ni secretos.
--
-- Objetos:
--   * ck_payment_intents_status          : CHECK de estados + UNKNOWN y CLOSED.
--   * ux_payment_intents_live_request    : indice unico parcial, un solo intent vivo por solicitud
--                                          (todo estado salvo ISSUE_FAILED y CLOSED).
--   * payment_intents.source_event_id    : eventId de request.resolved que origino el intent
--                                          (UUID, nullable) + ux_payment_intents_source_event (unico).
--   * payment_intents.patient_hmac_kid   : version de la llave HMAC con la que se calculo patient_hmac
--                                          (nullable: las filas anteriores no la registraron).
--   * payments.consumed_commands         : comandos/eventos ya consumidos y su resultado, para que un
--                                          replay devuelva el mismo outcome y nunca cree el intent
--                                          rechazado (F-02).
--
-- Reversion (solo si ningun intent usa UNKNOWN/CLOSED; en otro caso se migran antes esas filas):
--   BEGIN;
--   DROP TABLE payments.consumed_commands;
--   DROP INDEX payments.ux_payment_intents_live_request;
--   DROP INDEX payments.ux_payment_intents_source_event;
--   ALTER TABLE payments.payment_intents DROP COLUMN patient_hmac_kid;
--   ALTER TABLE payments.payment_intents DROP COLUMN source_event_id;
--   ALTER TABLE payments.payment_intents DROP CONSTRAINT ck_payment_intents_status;
--   ALTER TABLE payments.payment_intents ADD CONSTRAINT ck_payment_intents_status CHECK (status IN (
--       'ASSESSING', 'ISSUING', 'ISSUED', 'ISSUE_FAILED', 'RISK_PENDING',
--       'PAID', 'REVIEW_REQUIRED', 'EXPIRED', 'CANCELLED'));
--   DELETE FROM flyway_schema_history WHERE version = '20261212.1100';
--   COMMIT;

-- Precondicion del indice unico: si una base ya tuviera dos intents vivos de una misma solicitud
-- (M2 solo impedia repetir attempt_number), la migracion se detiene con un mensaje claro en lugar de
-- fallar a medias. Resolver a mano esas filas (cerrar o marcar ISSUE_FAILED las que no sirvan).
DO $$
DECLARE
    duplicated bigint;
BEGIN
    SELECT count(*) INTO duplicated FROM (
        SELECT appointment_request_id
        FROM payments.payment_intents
        WHERE status NOT IN ('ISSUE_FAILED', 'CLOSED')
        GROUP BY appointment_request_id
        HAVING count(*) > 1
    ) d;
    IF duplicated > 0 THEN
        RAISE EXCEPTION 'M-unknown: % solicitud(es) tienen mas de un intent vivo; resolverlas antes de migrar', duplicated;
    END IF;
END $$;

ALTER TABLE payments.payment_intents DROP CONSTRAINT ck_payment_intents_status;
ALTER TABLE payments.payment_intents ADD CONSTRAINT ck_payment_intents_status CHECK (status IN (
    'ASSESSING', 'ISSUING', 'ISSUED', 'ISSUE_FAILED', 'UNKNOWN', 'RISK_PENDING',
    'PAID', 'REVIEW_REQUIRED', 'EXPIRED', 'CANCELLED', 'CLOSED'));

-- Un solo intent vivo por solicitud. EXPIRED, CANCELLED, REVIEW_REQUIRED, UNKNOWN y PAID siguen
-- bloqueando; solo ISSUE_FAILED y CLOSED liberan la solicitud para un intent nuevo (reintento).
CREATE UNIQUE INDEX ux_payment_intents_live_request
    ON payments.payment_intents (appointment_request_id)
    WHERE status NOT IN ('ISSUE_FAILED', 'CLOSED');

ALTER TABLE payments.payment_intents ADD COLUMN source_event_id UUID;
ALTER TABLE payments.payment_intents ADD COLUMN patient_hmac_kid VARCHAR(50);
ALTER TABLE payments.payment_intents ADD CONSTRAINT ck_payment_intents_patient_hmac_kid
    CHECK (patient_hmac_kid IS NULL OR patient_hmac_kid ~ '^[A-Za-z0-9._-]{1,50}$');

-- El mismo evento request.resolved no crea dos intents (los NULL de filas anteriores no chocan).
CREATE UNIQUE INDEX ux_payment_intents_source_event
    ON payments.payment_intents (source_event_id);

-- Un comando rechazado no inserta intent, asi que ni source_event_id ni el indice de intent vivo lo
-- deduplican: el rechazo y la creacion insertan aqui, en la misma transaccion que el outbox.
-- command_id es el eventId del evento o el id del comando; un replay lee el mismo outcome.
CREATE TABLE payments.consumed_commands (
    command_id  UUID PRIMARY KEY,
    outcome     VARCHAR(40)  NOT NULL,
    request_id  UUID         NOT NULL,
    reason      VARCHAR(100),
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_consumed_commands_outcome CHECK (outcome ~ '^[A-Z][A-Z0-9_]*$')
);

CREATE INDEX idx_consumed_commands_request
    ON payments.consumed_commands (request_id);
