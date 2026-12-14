-- Clasificacion sin datos personales de los mensajes asociados a un pago digital.
ALTER TABLE automation.outbound_messages
    ADD COLUMN payment_message_kind VARCHAR(16) NULL,
    ADD CONSTRAINT ck_outbound_messages_payment_message_kind
        CHECK (payment_message_kind IS NULL OR payment_message_kind IN ('QR', 'QR_RESEND', 'PROGRESS', 'NOTICE'));
