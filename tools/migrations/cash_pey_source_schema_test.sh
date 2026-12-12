#!/usr/bin/env bash
set -euo pipefail

repo_root=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)
migration="$repo_root/clinerya-app/src/main/resources/db/migration/V20261212_1200__cash_pey_source.sql"
db_name="cash_pey_test_${BASHPID:-$$}"
cleanup() { dropdb --if-exists -- "$db_name" >/dev/null 2>&1 || true; }
trap cleanup EXIT
fail() { printf 'FAIL: %s\n' "$1" >&2; exit 1; }
assert_scalar() {
    local description=$1 query=$2 expected=$3 actual
    actual=$(psql -X -A -t -v ON_ERROR_STOP=1 --dbname="$db_name" --command="$query")
    [[ "$actual" == "$expected" ]] || fail "$description (esperado: $expected; obtenido: $actual)"
    printf 'PASS: %s\n' "$description"
}

createdb -- "$db_name"
psql -X -v ON_ERROR_STOP=1 --dbname="$db_name" <<'SQL'
CREATE SCHEMA cash;
CREATE TABLE cash.cash_tickets (
 id uuid PRIMARY KEY, cash_session_id uuid NOT NULL, clinic_id uuid NOT NULL,
 created_by_staff_id uuid NOT NULL, patient_id uuid NOT NULL, folio integer NOT NULL,
 total_amount numeric(38,2) NOT NULL, created_at timestamp NOT NULL,
 status varchar(255) NOT NULL CHECK (status IN ('ACTIVE','VOIDED'))
);
CREATE TABLE cash.cash_payment_lines (
 id uuid PRIMARY KEY, ticket_id uuid NOT NULL, amount numeric(38,2) NOT NULL,
 method varchar(255) NOT NULL CHECK (method IN ('CASH','TRANSFER','CARD','CHECK'))
);
INSERT INTO cash.cash_tickets VALUES (
 '10000000-0000-0000-0000-000000000001', '20000000-0000-0000-0000-000000000001',
 '30000000-0000-0000-0000-000000000001', '40000000-0000-0000-0000-000000000001',
 '50000000-0000-0000-0000-000000000001', 1, 10, now(), 'ACTIVE');
SQL
psql -X -v ON_ERROR_STOP=1 --dbname="$db_name" --file="$migration"

assert_scalar 'tickets históricos migran como MANUAL' \
 "SELECT source FROM cash.cash_tickets WHERE id='10000000-0000-0000-0000-000000000001'" 'MANUAL'
assert_scalar 'patient_id sigue NOT NULL' \
 "SELECT is_nullable FROM information_schema.columns WHERE table_schema='cash' AND table_name='cash_tickets' AND column_name='patient_id'" 'NO'

psql -X -v ON_ERROR_STOP=1 --dbname="$db_name" <<'SQL'
INSERT INTO cash.cash_tickets (id,source,source_ref,cash_session_id,clinic_id,created_by_staff_id,patient_id,folio,total_amount,created_at,status)
VALUES ('10000000-0000-0000-0000-000000000002','PEY','60000000-0000-0000-0000-000000000001',NULL,
 '30000000-0000-0000-0000-000000000001',NULL,'50000000-0000-0000-0000-000000000001',2,10,now(),'ACTIVE');
INSERT INTO cash.cash_payment_lines (id,ticket_id,amount,method)
VALUES ('70000000-0000-0000-0000-000000000001','10000000-0000-0000-0000-000000000002',10,'CODI');
DO $$ BEGIN
 INSERT INTO cash.cash_tickets (id,source,source_ref,cash_session_id,clinic_id,created_by_staff_id,patient_id,folio,total_amount,created_at,status)
 VALUES ('10000000-0000-0000-0000-000000000003','PEY','60000000-0000-0000-0000-000000000001',NULL,
 '30000000-0000-0000-0000-000000000001',NULL,'50000000-0000-0000-0000-000000000001',3,10,now(),'ACTIVE');
 RAISE EXCEPTION 'duplicate PEY source_ref accepted';
EXCEPTION WHEN unique_violation THEN NULL; END $$;
DO $$ BEGIN
 INSERT INTO cash.cash_tickets (id,source,source_ref,cash_session_id,clinic_id,created_by_staff_id,patient_id,folio,total_amount,created_at,status)
 VALUES ('10000000-0000-0000-0000-000000000004','MANUAL',NULL,NULL,
 '30000000-0000-0000-0000-000000000001','40000000-0000-0000-0000-000000000001',
 '50000000-0000-0000-0000-000000000001',4,10,now(),'ACTIVE');
 RAISE EXCEPTION 'manual ticket with null session accepted';
EXCEPTION WHEN check_violation THEN NULL; END $$;
SQL
printf 'PASS: PEY sin caja/empleado y CODI aceptados; PEY duplicado y MANUAL sin caja rechazados.\n'
