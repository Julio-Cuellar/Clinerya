-- Objetivo: guardar credenciales y estado del bot de Telegram por clínica.
-- Objetos: automation.clinic_telegram_settings.
-- Reversión: DROP TABLE automation.clinic_telegram_settings;
CREATE TABLE automation.clinic_telegram_settings (
    clinic_id uuid PRIMARY KEY,
    bot_token_enc text NOT NULL,
    bot_username varchar(255) NOT NULL,
    webhook_key varchar(128) NOT NULL UNIQUE,
    webhook_secret_enc text NOT NULL,
    webhook_registered_at timestamp,
    verified_at timestamp,
    webhook_verified_at timestamp,
    updated_at timestamp NOT NULL DEFAULT now()
);
