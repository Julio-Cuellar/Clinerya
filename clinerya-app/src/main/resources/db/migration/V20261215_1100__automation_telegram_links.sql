-- Objetivo: vincular chats de Telegram a pacientes y recordar el canal preferido.
-- Objetos: automation.telegram_links, automation.contact_channels, automation.telegram_callback_options.
-- Reversión: DROP TABLE automation.telegram_callback_options; DROP TABLE automation.contact_channels; DROP TABLE automation.telegram_links;
CREATE TABLE automation.telegram_links (
    clinic_id uuid NOT NULL,
    chat_id bigint NOT NULL,
    phone varchar(32) NOT NULL,
    linked_at timestamp NOT NULL DEFAULT now(),
    PRIMARY KEY (clinic_id, chat_id),
    UNIQUE (clinic_id, phone)
);

CREATE TABLE automation.contact_channels (
    clinic_id uuid NOT NULL,
    phone varchar(32) NOT NULL,
    channel varchar(20) NOT NULL DEFAULT 'WHATSAPP',
    updated_at timestamp NOT NULL DEFAULT now(),
    PRIMARY KEY (clinic_id, phone),
    CONSTRAINT ck_automation_contact_channels_channel CHECK (channel IN ('WHATSAPP', 'TELEGRAM'))
);

CREATE TABLE automation.telegram_callback_options (
    clinic_id uuid NOT NULL,
    chat_id bigint NOT NULL,
    callback_data varchar(64) NOT NULL,
    option_id text NOT NULL,
    created_at timestamp NOT NULL DEFAULT now(),
    PRIMARY KEY (clinic_id, chat_id, callback_data)
);
