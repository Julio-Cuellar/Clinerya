#!/usr/bin/env bash
set -euo pipefail

repo_root=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)
migration="$repo_root/clinerya-app/src/main/resources/db/migration/V20261216_0900__payments_digital_payments_audit.sql"
db_name="dpa_schema_${BASHPID:-$$}"

createdb -- "$db_name"
trap 'dropdb --if-exists -- "$db_name"' EXIT
psql -X -v ON_ERROR_STOP=1 --dbname="$db_name" <<'SQL'
CREATE SCHEMA payments;
CREATE TABLE payments.payment_intents (
    id UUID PRIMARY KEY, clinic_id UUID NOT NULL, patient_id UUID NOT NULL, status VARCHAR(20) NOT NULL,
    failure_reason VARCHAR(100), created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
INSERT INTO payments.payment_intents (id, clinic_id, patient_id, status)
VALUES ('10000000-0000-0000-0000-000000000001','20000000-0000-0000-0000-000000000001',
        '30000000-0000-0000-0000-000000000001','ISSUING');
SQL
psql -X -v ON_ERROR_STOP=1 --dbname="$db_name" --file="$migration"
psql -X -v ON_ERROR_STOP=1 --dbname="$db_name" <<'SQL'
DO $$
DECLARE count_rows INTEGER;
BEGIN
    SELECT count(*) INTO count_rows FROM payments.payment_intent_status_log
     WHERE intent_id = '10000000-0000-0000-0000-000000000001' AND backfilled;
    IF count_rows <> 1 THEN RAISE EXCEPTION 'El respaldo inicial debe ser único'; END IF;
    UPDATE payments.payment_intents SET status = 'UNKNOWN' WHERE id = '10000000-0000-0000-0000-000000000001';
    UPDATE payments.payment_intents SET failure_reason = 'PEY_TIMEOUT' WHERE id = '10000000-0000-0000-0000-000000000001';
    SELECT count(*) INTO count_rows FROM payments.payment_intent_status_log
     WHERE intent_id = '10000000-0000-0000-0000-000000000001' AND NOT backfilled;
    IF count_rows <> 1 THEN RAISE EXCEPTION 'Un cambio de estado agrega exactamente una fila'; END IF;
END;
$$;
SQL
printf 'PASS: esquema y bitácora de estados de pagos digitales.\n'
