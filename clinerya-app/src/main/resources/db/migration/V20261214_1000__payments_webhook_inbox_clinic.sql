-- CLINYA-2 F3. Propietario: modulo payments, sin llaves foraneas.
--
-- Objetivo: conservar la clinica cuya firma se verifico al recibir el webhook de Pey.
-- Objetos: payments.pey_webhook_inbox.clinic_id (UUID nullable) e idx_pey_webhook_inbox_clinic.
-- Las filas previas y los avisos de la ruta global conservan clinic_id en NULL.
--
-- Reversion: se pierde la clinica asociada a cada aviso. Se conservan las filas.
--   BEGIN;
--   DROP INDEX payments.idx_pey_webhook_inbox_clinic;
--   ALTER TABLE payments.pey_webhook_inbox DROP COLUMN clinic_id;
--   DELETE FROM flyway_schema_history WHERE version = '20261214.1000';
--   COMMIT;

ALTER TABLE payments.pey_webhook_inbox ADD COLUMN clinic_id UUID;

CREATE INDEX idx_pey_webhook_inbox_clinic
    ON payments.pey_webhook_inbox (clinic_id) WHERE clinic_id IS NOT NULL;
