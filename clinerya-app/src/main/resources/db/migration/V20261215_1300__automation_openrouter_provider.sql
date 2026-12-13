-- Objetivo: permitir OpenRouter en credenciales y selección de agente por clínica.
-- Objetos: CHECK de automation.clinic_agent_credentials.provider y clinic_channel_settings.active_agent.
-- Reversión: borrar credenciales OPENROUTER y poner active_agent a NULL donde sea OPENROUTER;
--            restaurar ambos CHECK limitados a GEMINI y DEEPSEEK.

ALTER TABLE automation.clinic_agent_credentials
    DROP CONSTRAINT clinic_agent_credentials_provider_check;
ALTER TABLE automation.clinic_agent_credentials
    ADD CONSTRAINT clinic_agent_credentials_provider_check
    CHECK (provider IN ('GEMINI', 'DEEPSEEK', 'OPENROUTER'));

ALTER TABLE automation.clinic_channel_settings
    DROP CONSTRAINT ck_channel_settings_active_agent;
ALTER TABLE automation.clinic_channel_settings
    ADD CONSTRAINT ck_channel_settings_active_agent
    CHECK (active_agent IS NULL OR active_agent IN ('GEMINI', 'DEEPSEEK', 'OPENROUTER'));
