-- CLINYA-67 (B8) · Bandeja del webhook de Pey: vinculo con el intent, referencia del metadato y fecha de pago.
-- Plan CLINYA-2 v4.19: D-5, §3 (webhook -> RISK_PENDING), §4 (UNKNOWN -> RISK_PENDING por referencia), B16.
-- Propietario: modulo payments (esquema payments). Sin llaves foraneas hacia otros modulos (regla 1.6);
-- payment_intent_id es un id de correlacion interno al modulo y no lleva FK para no bloquear la bandeja.
-- Sin PII (I9): solo ids, instantes y codigos.
--
-- Objetos (todos sobre payments.pey_webhook_inbox):
--   * intent_ref        : UUID del metadato que Payments mando al emitir (metadata.externalMetadata.intentId del
--                         webhook de Pey). Permite enlazar un intent en UNKNOWN, que no guardo el cobro. Nulo si
--                         el cuerpo no lo trae o no es un UUID valido.
--   * paid_at           : instante de pago de Pey (datePaid, segundos) ya normalizado a TIMESTAMPTZ. La
--                         elegibilidad temporal se decide con el (nunca con la cabecera del webhook).
--   * payment_intent_id : intent al que B8 vinculo la fila. Obligatorio cuando status = 'PROCESSED'
--                         (CHECK ... NOT VALID: se valida para filas nuevas y no revisa las anteriores).
--   * idx_pey_webhook_inbox_charge : busca las demas notificaciones de un mismo cobro (señal
--                         previousWebhooksForIntent del antifraude).
-- Los datos existentes no se tocan: las filas anteriores quedan con las columnas nuevas en NULL y B8 las lee
-- igual (intent_ref y paid_at NULL => se ligan solo por charge_id y, sin paid_at, pasan a revision).
--
-- Reversion (se pierde el vinculo, el metadato y la fecha de pago de la bandeja; el cuerpo crudo se conserva):
--   BEGIN;
--   DROP INDEX payments.idx_pey_webhook_inbox_charge;
--   ALTER TABLE payments.pey_webhook_inbox DROP CONSTRAINT ck_pey_webhook_inbox_processed_link;
--   ALTER TABLE payments.pey_webhook_inbox DROP COLUMN payment_intent_id;
--   ALTER TABLE payments.pey_webhook_inbox DROP COLUMN paid_at;
--   ALTER TABLE payments.pey_webhook_inbox DROP COLUMN intent_ref;
--   DELETE FROM flyway_schema_history WHERE version = '20261213.0900';
--   COMMIT;

ALTER TABLE payments.pey_webhook_inbox ADD COLUMN intent_ref UUID;
ALTER TABLE payments.pey_webhook_inbox ADD COLUMN paid_at TIMESTAMPTZ;
ALTER TABLE payments.pey_webhook_inbox ADD COLUMN payment_intent_id UUID;

ALTER TABLE payments.pey_webhook_inbox ADD CONSTRAINT ck_pey_webhook_inbox_processed_link
    CHECK (status <> 'PROCESSED' OR payment_intent_id IS NOT NULL) NOT VALID;

CREATE INDEX idx_pey_webhook_inbox_charge
    ON payments.pey_webhook_inbox (charge_id) WHERE charge_id IS NOT NULL;
