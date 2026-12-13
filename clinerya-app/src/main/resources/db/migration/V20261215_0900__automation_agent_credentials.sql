-- Objetivo: separar las credenciales/modelo/verificación por proveedor y elegir el agente activo.
-- Objetos: automation.clinic_agent_credentials, clinic_channel_settings.active_agent y su restricción.
-- Reversión manual: DROP TABLE automation.clinic_agent_credentials; ALTER TABLE automation.clinic_channel_settings DROP COLUMN active_agent;

CREATE TABLE automation.clinic_agent_credentials (
    clinic_id uuid NOT NULL,
    provider varchar(20) NOT NULL CHECK (provider IN ('GEMINI', 'DEEPSEEK')),
    api_key_enc text,
    model varchar(60),
    verified_at timestamp,
    notice_accepted_at timestamp,
    updated_by uuid,
    updated_at timestamp,
    PRIMARY KEY (clinic_id, provider)
);

ALTER TABLE automation.clinic_channel_settings ADD COLUMN active_agent varchar(20);
ALTER TABLE automation.clinic_channel_settings ADD CONSTRAINT ck_channel_settings_active_agent
    CHECK (active_agent IS NULL OR active_agent IN ('GEMINI', 'DEEPSEEK'));

INSERT INTO automation.clinic_agent_credentials
    (clinic_id, provider, api_key_enc, model, verified_at, updated_by, updated_at)
SELECT clinic_id, 'GEMINI', gemini_api_key, gemini_model, gemini_verified_at, updated_by, updated_at
FROM automation.clinic_channel_settings
WHERE gemini_api_key IS NOT NULL;

UPDATE automation.clinic_channel_settings SET active_agent = 'GEMINI'
WHERE gemini_api_key IS NOT NULL;
