-- Objetivo: permitir guardar ajustes de clínica sin las columnas heredadas de Gemini (ahora viven en clinic_agent_credentials).
-- Objetos: automation.clinic_channel_settings.gemini_model (deja de ser NOT NULL).
-- Reversión: UPDATE automation.clinic_channel_settings SET gemini_model = 'gemini-2.5-flash' WHERE gemini_model IS NULL;
--            ALTER TABLE automation.clinic_channel_settings ALTER COLUMN gemini_model SET NOT NULL;

ALTER TABLE automation.clinic_channel_settings ALTER COLUMN gemini_model DROP NOT NULL;
