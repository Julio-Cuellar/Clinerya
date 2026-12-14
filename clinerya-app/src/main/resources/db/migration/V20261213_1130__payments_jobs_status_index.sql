-- CLINYA-78 (B12) · Indices de apoyo de los jobs de expiracion y conciliacion de Payments.
-- Plan CLINYA-2 v4.19: §4 (filas que nombran a B12), E3, D-7, I12.
-- Propietario: modulo payments (esquema payments). Solo indices: no cambia columnas, datos ni restricciones y no
-- tiene llaves foraneas (regla 1.6). Sin PII ni secretos.
--
-- Objetivo: que cada ejecucion de los jobs (cada minuto, con lotes) lea solo lo que esta atascado y no recorra la
-- tabla entera de intents ni de la bandeja.
--
-- Objetos:
--   * idx_payment_intents_stuck_status    : (status, updated_at) parcial sobre los estados que B12 vigila
--                                           (ASSESSING, ISSUING, UNKNOWN, RISK_PENDING, EXPIRED, CANCELLED). Los
--                                           intents ISSUED ya tienen idx_payment_intents_issued_expiry (M2).
--   * idx_pey_webhook_inbox_intent_ref    : intent_ref parcial; la prueba «no hay fila RECEIVED/FAILED para ese cobro»
--                                           mira tambien el metadato del intent (UNKNOWN no guardo el cobro).
--   * idx_pey_webhook_inbox_unparseable   : filas UNPARSEABLE (pocas) para buscar si alguna menciona un cobro.
--
-- Reversion (solo borra indices; las consultas siguen funcionando, mas lentas):
--   BEGIN;
--   DROP INDEX payments.idx_pey_webhook_inbox_unparseable;
--   DROP INDEX payments.idx_pey_webhook_inbox_intent_ref;
--   DROP INDEX payments.idx_payment_intents_stuck_status;
--   DELETE FROM flyway_schema_history WHERE version = '20261213.1130';
--   COMMIT;

CREATE INDEX idx_payment_intents_stuck_status
    ON payments.payment_intents (status, updated_at)
    WHERE status IN ('ASSESSING', 'ISSUING', 'UNKNOWN', 'RISK_PENDING', 'EXPIRED', 'CANCELLED');

CREATE INDEX idx_pey_webhook_inbox_intent_ref
    ON payments.pey_webhook_inbox (intent_ref)
    WHERE intent_ref IS NOT NULL AND status IN ('RECEIVED', 'FAILED');

CREATE INDEX idx_pey_webhook_inbox_unparseable
    ON payments.pey_webhook_inbox (received_at)
    WHERE status = 'UNPARSEABLE';
