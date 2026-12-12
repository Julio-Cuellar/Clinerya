-- CLINYA-66 (B6) · Texto del QR de Pey en el intent. Plan CLINYA-2 v4.19, §3 y §8.
-- Propietario: modulo payments (esquema payments). Sin llaves foraneas ni PII.
--
-- Objetivo: B6 recibe de Pey el texto del QR (qrString) al emitir el cobro y esa es la unica vez que Pey lo
-- entrega (no hay consulta posterior del texto). El evento payment.codi.issued no lo lleva (contrato de A4: solo
-- ids), asi que se guarda en el intent para que el flujo de entrega al paciente lo lea por intentId. Es un dato
-- sensible de cobro: nunca se loguea ni viaja en eventos.
--
-- Objetos:
--   * payment_intents.qr_payload : TEXT nullable (solo los intents emitidos por QR lo llenan), maximo 4000
--                                  caracteres (ck_payment_intents_qr_payload).
--
-- Reversion (se pierde el texto de los QR ya emitidos, que seguiran siendo cobrables en Pey hasta expirar):
--   BEGIN;
--   ALTER TABLE payments.payment_intents DROP CONSTRAINT ck_payment_intents_qr_payload;
--   ALTER TABLE payments.payment_intents DROP COLUMN qr_payload;
--   DELETE FROM flyway_schema_history WHERE version = '20261213.1000';
--   COMMIT;

ALTER TABLE payments.payment_intents ADD COLUMN qr_payload TEXT;
ALTER TABLE payments.payment_intents ADD CONSTRAINT ck_payment_intents_qr_payload
    CHECK (qr_payload IS NULL OR char_length(qr_payload) BETWEEN 1 AND 4000);
