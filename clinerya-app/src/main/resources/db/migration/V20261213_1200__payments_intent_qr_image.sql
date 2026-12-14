-- Imagen del QR de Pey en el intent. Plan CLINYA-2 v4.19, §3 y §8 (entrega del QR, A4b).
-- Propietario: modulo payments (esquema payments). Sin llaves foraneas ni PII.
--
-- Objetivo: un QR CoDi se paga escaneandolo; el texto (qr_payload) no basta. Pey devuelve el QR ya dibujado
-- (qrImage, PNG) en la misma respuesta que lo crea y no lo vuelve a entregar, asi que se guarda en el intent para
-- que Automation lo lea por intentId y lo envie como imagen. Es un dato sensible de cobro (equivale al texto del
-- QR): nunca se loguea ni viaja en eventos.
--
-- Objetos:
--   * payment_intents.qr_image : BYTEA nullable (PNG ya decodificado; solo los intents emitidos por QR con imagen
--                                valida lo llenan), de 1 a 262144 bytes (ck_payment_intents_qr_image).
--
-- Reversion (se pierde la imagen de los QR ya emitidos; el texto sigue en qr_payload):
--   BEGIN;
--   ALTER TABLE payments.payment_intents DROP CONSTRAINT ck_payment_intents_qr_image;
--   ALTER TABLE payments.payment_intents DROP COLUMN qr_image;
--   DELETE FROM flyway_schema_history WHERE version = '20261213.1200';
--   COMMIT;

ALTER TABLE payments.payment_intents ADD COLUMN qr_image BYTEA;
ALTER TABLE payments.payment_intents ADD CONSTRAINT ck_payment_intents_qr_image
    CHECK (qr_image IS NULL OR octet_length(qr_image) BETWEEN 1 AND 262144);
