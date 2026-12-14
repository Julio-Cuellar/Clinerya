#!/usr/bin/env bash
# Verifica la tabla por proveedor, su clave primaria, el agente activo y el relleno de Gemini.
set -euo pipefail

repo_root=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)
migration="$repo_root/clinerya-app/src/main/resources/db/migration/V20261215_0900__automation_agent_credentials.sql"
db_name="automation_agent_credentials_test_${BASHPID:-$$}"
cleanup() { dropdb --if-exists -- "$db_name" >/dev/null 2>&1 || true; }
trap cleanup EXIT
createdb -- "$db_name"
psql -X -v ON_ERROR_STOP=1 --dbname="$db_name" <<'SQL'
CREATE SCHEMA automation;
CREATE TABLE automation.clinic_channel_settings (
 clinic_id uuid PRIMARY KEY, gemini_api_key text, gemini_model varchar(60), gemini_verified_at timestamp,
 updated_by uuid, updated_at timestamp
);
INSERT INTO automation.clinic_channel_settings(clinic_id,gemini_api_key,gemini_model,gemini_verified_at)
VALUES ('10000000-0000-0000-0000-000000000001','ENC_GCM:test','gemini-2.5-flash','2026-12-10 10:00:00');
SQL
psql -X -v ON_ERROR_STOP=1 --dbname="$db_name" --file="$migration"
psql -X -v ON_ERROR_STOP=1 --dbname="$db_name" <<'SQL'
DO $$ BEGIN
 IF (SELECT count(*) FROM automation.clinic_agent_credentials) <> 1 THEN RAISE EXCEPTION 'No se rellenó Gemini'; END IF;
 IF (SELECT api_key_enc FROM automation.clinic_agent_credentials WHERE provider='GEMINI') <> 'ENC_GCM:test' THEN RAISE EXCEPTION 'Cambió el valor cifrado'; END IF;
 IF (SELECT active_agent FROM automation.clinic_channel_settings) <> 'GEMINI' THEN RAISE EXCEPTION 'Gemini no quedó activo'; END IF;
 BEGIN
  UPDATE automation.clinic_channel_settings SET active_agent='UNKNOWN';
  RAISE EXCEPTION 'Se aceptó proveedor desconocido';
 EXCEPTION WHEN check_violation THEN NULL;
 END;
END $$;
SQL
printf 'PASS: credenciales migradas y proveedor activo restringido.\n'
