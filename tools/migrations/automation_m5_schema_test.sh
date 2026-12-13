#!/usr/bin/env bash
# Prueba de la migracion M5 (CLINYA-73, A1): automation.appointment_requests espera el anticipo.
# Requiere PostgreSQL (createdb/dropdb/psql en el PATH, con un rol que pueda crear bases). Sigue el patron
# de payments_m2_schema_test.sh. Cubre base vacia y base con datos previos (regla 1.7): aplica V60, V68 y V74
# sobre un stub minimo de automation.conversations y automation.clinic_channel_settings (tablas de
# migraciones anteriores que V68 altera), inserta una solicitud heredada y despues aplica M5.
# Prerrequisitos de la cadena: V74 altera automation.agent_pending_actions, que crea V68.
set -euo pipefail

repo_root=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)
migrations="$repo_root/clinerya-app/src/main/resources/db/migration"
m5="$migrations/V20261212_1000__automation_awaiting_payment.sql"
db_name="m5_test_schema_${BASHPID:-$$}"

cleanup() {
    dropdb --if-exists -- "$db_name" >/dev/null 2>&1 || true
}
trap cleanup EXIT

fail() {
    printf 'FAIL: %s\n' "$1" >&2
    exit 1
}

assert_scalar() {
    local description=$1
    local query=$2
    local expected=$3
    local actual
    actual=$(psql -X -A -t -v ON_ERROR_STOP=1 --dbname="$db_name" --command="$query")
    [[ "$actual" == "$expected" ]] || fail "$description (esperado: $expected; obtenido: $actual)"
    printf 'PASS: %s\n' "$description"
}

createdb -- "$db_name"

# Estado previo: tabla heredada de V60 (con su FK a conversations, que existe en el modulo) y V74.
psql -X -v ON_ERROR_STOP=1 --dbname="$db_name" <<'SQL'
CREATE SCHEMA automation;
CREATE TABLE automation.conversations (id uuid PRIMARY KEY);
CREATE TABLE automation.clinic_channel_settings (clinic_id uuid PRIMARY KEY);
SQL
psql -X -v ON_ERROR_STOP=1 --dbname="$db_name" --file="$migrations/V60__automation_appointment_requests.sql"
psql -X -v ON_ERROR_STOP=1 --dbname="$db_name" --file="$migrations/V68__automation_conversational_agent.sql"
psql -X -v ON_ERROR_STOP=1 --dbname="$db_name" --file="$migrations/V74__automation_request_service.sql"
psql -X -v ON_ERROR_STOP=1 --dbname="$db_name" <<'SQL'
INSERT INTO automation.conversations (id) VALUES ('10000000-0000-0000-0000-000000000001');
INSERT INTO automation.appointment_requests (
    id, clinic_id, conversation_id, patient_id, patient_phone, doctor_staff_id, start_at, end_at,
    hold_id, status, created_at
) VALUES (
    '20000000-0000-0000-0000-000000000001', '30000000-0000-0000-0000-000000000001',
    '10000000-0000-0000-0000-000000000001', '40000000-0000-0000-0000-000000000001', '5215512345678',
    '50000000-0000-0000-0000-000000000001', '2026-12-14 10:00', '2026-12-14 10:30',
    '60000000-0000-0000-0000-000000000001', 'PENDING', '2026-12-12 09:00'
);
SQL

psql -X -v ON_ERROR_STOP=1 --dbname="$db_name" --file="$m5"

assert_scalar \
    'la solicitud heredada conserva su estado y recibe los valores por defecto del anticipo' \
    "SELECT (status = 'PENDING' AND valid_until IS NULL AND payment_event_adopted = false AND active_intent_id IS NULL AND active_attempt = 0 AND deposit_cents IS NULL)::int FROM automation.appointment_requests WHERE id = '20000000-0000-0000-0000-000000000001';" \
    '1'
assert_scalar \
    'valid_until es timestamptz' \
    "SELECT (data_type = 'timestamp with time zone')::int FROM information_schema.columns WHERE table_schema = 'automation' AND table_name = 'appointment_requests' AND column_name = 'valid_until';" \
    '1'
assert_scalar \
    'status admite PAYMENT_BOOKING_FAILED (22 caracteres)' \
    "SELECT (character_maximum_length >= 22)::int FROM information_schema.columns WHERE table_schema = 'automation' AND table_name = 'appointment_requests' AND column_name = 'status';" \
    '1'

psql -X -v ON_ERROR_STOP=1 --dbname="$db_name" <<'SQL'
-- Los tres estados nuevos se aceptan.
UPDATE automation.appointment_requests SET status = 'AWAITING_PAYMENT', valid_until = now() + interval '30 minutes',
    deposit_cents = 50000 WHERE id = '20000000-0000-0000-0000-000000000001';
UPDATE automation.appointment_requests SET status = 'PAYMENT_FAILED' WHERE id = '20000000-0000-0000-0000-000000000001';
UPDATE automation.appointment_requests SET status = 'PAYMENT_BOOKING_FAILED' WHERE id = '20000000-0000-0000-0000-000000000001';

DO $$
BEGIN
    UPDATE automation.appointment_requests SET status = 'INVENTADO' WHERE id = '20000000-0000-0000-0000-000000000001';
    RAISE EXCEPTION 'Se esperaba rechazo de un estado desconocido';
EXCEPTION WHEN check_violation THEN
    NULL;
END $$;

DO $$
BEGIN
    UPDATE automation.appointment_requests SET deposit_cents = 0 WHERE id = '20000000-0000-0000-0000-000000000001';
    RAISE EXCEPTION 'Se esperaba rechazo de deposit_cents = 0';
EXCEPTION WHEN check_violation THEN
    NULL;
END $$;

DO $$
BEGIN
    UPDATE automation.appointment_requests SET active_attempt = -1 WHERE id = '20000000-0000-0000-0000-000000000001';
    RAISE EXCEPTION 'Se esperaba rechazo de active_attempt negativo';
EXCEPTION WHEN check_violation THEN
    NULL;
END $$;

-- Bandeja de eventos: un event_id solo se consume una vez.
INSERT INTO automation.consumed_events (event_id) VALUES ('70000000-0000-0000-0000-000000000001');
DO $$
BEGIN
    INSERT INTO automation.consumed_events (event_id) VALUES ('70000000-0000-0000-0000-000000000001');
    RAISE EXCEPTION 'Se esperaba rechazo del event_id repetido';
EXCEPTION WHEN unique_violation THEN
    NULL;
END $$;
SQL
printf 'PASS: estados nuevos, CHECK de anticipo/intento y unicidad de consumed_events\n'

assert_scalar \
    'consumed_events no tiene llaves foraneas (regla 1.6)' \
    "SELECT count(*) FROM pg_constraint c JOIN pg_class t ON t.oid = c.conrelid JOIN pg_namespace n ON n.oid = t.relnamespace WHERE n.nspname = 'automation' AND t.relname = 'consumed_events' AND c.contype = 'f';" \
    '0'
assert_scalar \
    'las columnas nuevas no agregan llaves foraneas (solo queda la de conversation_id de V60)' \
    "SELECT count(*) FROM pg_constraint c JOIN pg_class t ON t.oid = c.conrelid JOIN pg_namespace n ON n.oid = t.relnamespace WHERE n.nspname = 'automation' AND t.relname = 'appointment_requests' AND c.contype = 'f';" \
    '1'
assert_scalar \
    'existe el indice parcial del barrido de I12' \
    "SELECT count(*) FROM pg_indexes WHERE schemaname = 'automation' AND indexname = 'idx_appointment_requests_payment_sweep' AND indexdef LIKE '%AWAITING_PAYMENT%payment_event_adopted%';" \
    '1'

printf 'OK: M5 validada sobre base con datos previos\n'
