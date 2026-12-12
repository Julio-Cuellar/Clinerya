-- Imagen en la cola de salida de WhatsApp. Plan CLINYA-2 v4.19, §3 y §8 (entrega del QR de cobro, A4b).
-- Propietario: modulo automation (esquema automation). Sin llaves foraneas.
--
-- Objetivo: el QR de cobro de Pey debe llegar al paciente como imagen escaneable. El mensaje encolado puede traer
-- el PNG y su pie de foto; el texto del mensaje (body) sigue siendo el respaldo completo si la imagen no se puede
-- entregar. La imagen es dato sensible de cobro: el despachador la borra al enviar o al fallar definitivamente, de
-- modo que no queda en la tabla una vez que el mensaje es terminal.
--
-- Objetos (todos nullable; los mensajes existentes no cambian):
--   * outbound_messages.image_png     : BYTEA, de 1 a 262144 bytes (ck_outbound_messages_image_png)
--   * outbound_messages.image_caption : TEXT, hasta 1024 caracteres (limite de Meta; ck_outbound_messages_image_caption)
--
-- Reversion (se pierden las imagenes de los mensajes aun pendientes; su texto de respaldo se conserva):
--   BEGIN;
--   ALTER TABLE automation.outbound_messages DROP CONSTRAINT ck_outbound_messages_image_caption;
--   ALTER TABLE automation.outbound_messages DROP CONSTRAINT ck_outbound_messages_image_png;
--   ALTER TABLE automation.outbound_messages DROP COLUMN image_caption;
--   ALTER TABLE automation.outbound_messages DROP COLUMN image_png;
--   DELETE FROM flyway_schema_history WHERE version = '20261213.1300';
--   COMMIT;

ALTER TABLE automation.outbound_messages
    ADD COLUMN image_png     BYTEA,
    ADD COLUMN image_caption TEXT;

ALTER TABLE automation.outbound_messages
    ADD CONSTRAINT ck_outbound_messages_image_png
        CHECK (image_png IS NULL OR octet_length(image_png) BETWEEN 1 AND 262144),
    ADD CONSTRAINT ck_outbound_messages_image_caption
        CHECK (image_caption IS NULL OR char_length(image_caption) BETWEEN 1 AND 1024);
