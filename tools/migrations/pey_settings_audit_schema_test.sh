#!/usr/bin/env bash
set -euo pipefail

repo_root=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)
migration="$repo_root/clinerya-app/src/main/resources/db/migration/V20261214_1100__payments_pey_settings_audit.sql"
db_name="pcb_audit_${BASHPID:-$$}"

createdb -- "$db_name"
trap 'dropdb --if-exists -- "$db_name"' EXIT
psql -X -v ON_ERROR_STOP=1 --dbname="$db_name" <<'SQL'
CREATE SCHEMA payments;
SQL
psql -X -v ON_ERROR_STOP=1 --dbname="$db_name" --file="$migration"

psql -X -v ON_ERROR_STOP=1 --dbname="$db_name" <<'SQL'
DO $$
DECLARE
    clinic uuid := '10000000-0000-0000-0000-000000000001';
    actor uuid := '20000000-0000-0000-0000-000000000001';
    columns text[];
    stamp timestamptz;
BEGIN
    SELECT array_agg(column_name::text ORDER BY ordinal_position) INTO columns
    FROM information_schema.columns
    WHERE table_schema = 'payments' AND table_name = 'pey_settings_audit';
    IF columns IS DISTINCT FROM ARRAY['id', 'clinic_id', 'user_id', 'action', 'at'] THEN
        RAISE EXCEPTION 'Columnas de la bitácora inesperadas';
    END IF;

    INSERT INTO payments.pey_settings_audit (id, clinic_id, user_id, action, at)
    SELECT gen_random_uuid(), clinic, actor, action, '2026-12-14 07:00:00-06'
    FROM unnest(ARRAY['CREDENTIALS_UPDATED', 'ACCOUNT_UPDATED', 'SECRET_REMOVED_API_KEY',
        'SECRET_REMOVED_WEBHOOK_SECRET', 'WEBHOOK_KEY_ROTATED', 'CONNECTION_TESTED']) AS action;
    IF (SELECT count(*) FROM payments.pey_settings_audit WHERE clinic_id = clinic AND user_id = actor) <> 6 THEN
        RAISE EXCEPTION 'Faltan acciones de configuración';
    END IF;
    SELECT at INTO stamp FROM payments.pey_settings_audit WHERE action = 'ACCOUNT_UPDATED';
    IF stamp <> '2026-12-14 13:00:00Z'::timestamptz THEN
        RAISE EXCEPTION 'El instante debe conservar la zona';
    END IF;
    BEGIN
        INSERT INTO payments.pey_settings_audit VALUES (gen_random_uuid(), clinic, actor, 'UNKNOWN', now());
        RAISE EXCEPTION 'Se aceptó una acción desconocida';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
END;
$$;
SQL
printf 'PASS: bitácora limitada a metadatos, acciones previstas e instantes UTC.\n'
