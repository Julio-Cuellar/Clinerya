#!/usr/bin/env bash
# Verifica que la migración amplía ambos CHECK sin permitir agentes desconocidos.
set -euo pipefail

repo_root=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)
migration="$repo_root/clinerya-app/src/main/resources/db/migration/V20261215_1300__automation_openrouter_provider.sql"
db_name="automation_openrouter_provider_test_${BASHPID:-$$}"
cleanup() { dropdb --if-exists -- "$db_name" >/dev/null 2>&1 || true; }
trap cleanup EXIT
createdb -- "$db_name"
psql -X -v ON_ERROR_STOP=1 --dbname="$db_name" <<'SQL'
CREATE SCHEMA automation;
CREATE TABLE automation.clinic_agent_credentials (
 clinic_id uuid NOT NULL, provider varchar(20) NOT NULL CHECK (provider IN ('GEMINI','DEEPSEEK')),
 api_key_enc text NOT NULL, PRIMARY KEY(clinic_id,provider)
);
CREATE TABLE automation.clinic_channel_settings (
 clinic_id uuid PRIMARY KEY, active_agent varchar(20),
 CONSTRAINT ck_channel_settings_active_agent CHECK (active_agent IS NULL OR active_agent IN ('GEMINI','DEEPSEEK'))
);
SQL
psql -X -v ON_ERROR_STOP=1 --dbname="$db_name" --file="$migration"
psql -X -v ON_ERROR_STOP=1 --dbname="$db_name" <<'SQL'
INSERT INTO automation.clinic_agent_credentials(clinic_id,provider,api_key_enc)
VALUES ('10000000-0000-0000-0000-000000000001','OPENROUTER','ENC_GCM:test');
INSERT INTO automation.clinic_channel_settings(clinic_id,active_agent)
VALUES ('10000000-0000-0000-0000-000000000001','OPENROUTER');
DO $$ BEGIN
 BEGIN
  UPDATE automation.clinic_channel_settings SET active_agent='UNKNOWN';
  RAISE EXCEPTION 'Se aceptó proveedor desconocido';
 EXCEPTION WHEN check_violation THEN NULL;
 END;
END $$;
SQL
printf 'PASS: OpenRouter aceptado y proveedores desconocidos rechazados.\n'
