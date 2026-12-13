#!/usr/bin/env bash
# Prueba de esquema de V20261213_1200__payments_intent_qr_image.sql (imagen del QR de Pey). Requiere PostgreSQL con
# createdb/dropdb/psql en el PATH (mismo patron que payments_m_unknown_schema_test.sh).
# Escenarios: A) base vacia (M2 + M-unknown + esta); B) base con intents previos; C) reversion y reaplicacion.
set -euo pipefail

repo_root=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)
migration_dir="$repo_root/clinerya-app/src/main/resources/db/migration"
m2="$migration_dir/V20261209_2100__payments_intents_and_fraud_reviews.sql"
m_unknown="$migration_dir/V20261212_1100__payments_m_unknown.sql"
qr_payload_migration="$migration_dir/V20261213_1000__payments_intent_qr_payload.sql"
migration="$migration_dir/V20261213_1200__payments_intent_qr_image.sql"
suffix="${BASHPID:-$$}"
dbs=()

cleanup() {
    for db in "${dbs[@]:-}"; do
        [[ -n "$db" ]] && dropdb --if-exists -- "$db" >/dev/null 2>&1 || true
    done
}
trap cleanup EXIT

fail() {
    printf 'FAIL: %s\n' "$1" >&2
    exit 1
}

new_db() {
    NEW_DB="qr_image_test_${1}_${suffix}"
    dbs+=("$NEW_DB")
    createdb -- "$NEW_DB"
}

assert_scalar() {
    local db=$1 description=$2 query=$3 expected=$4 actual
    actual=$(psql -X -A -t -v ON_ERROR_STOP=1 --dbname="$db" --command="$query")
    [[ "$actual" == "$expected" ]] || fail "$description (esperado: $expected; obtenido: $actual)"
    printf 'PASS: %s\n' "$description"
}

assert_rejected() {
    local db=$1 description=$2 expected=$3 sql=$4 output
    if output=$(psql -X -v ON_ERROR_STOP=1 --dbname="$db" --command="$sql" 2>&1); then
        fail "$description (se esperaba rechazo y se acepto)"
    fi
    [[ "$output" == *"$expected"* ]] || fail "$description (rechazo por otra causa: $output)"
    printf 'PASS: %s\n' "$description"
}

insert_intent() { # db id request_id [qr_payload]
    psql -X -v ON_ERROR_STOP=1 --dbname="$1" --command="
        INSERT INTO payments.payment_intents (id, clinic_id, doctor_staff_id, appointment_request_id,
            patient_id, patient_hmac, channel, status, amount_cents)
        VALUES ('$2', '20000000-0000-0000-0000-000000000001', '50000000-0000-0000-0000-000000000001',
            '$3', '40000000-0000-0000-0000-000000000001', repeat('a', 64), 'QR', 'ISSUED', 15000);" >/dev/null
}

# ---------- Escenario A: base vacia ----------
new_db a; db_a=$NEW_DB
psql -X -v ON_ERROR_STOP=1 --dbname="$db_a" --file="$m2" >/dev/null
psql -X -v ON_ERROR_STOP=1 --dbname="$db_a" --file="$m_unknown" >/dev/null
psql -X -v ON_ERROR_STOP=1 --dbname="$db_a" --file="$qr_payload_migration" >/dev/null
psql -X -v ON_ERROR_STOP=1 --dbname="$db_a" --file="$migration" >/dev/null

assert_scalar "$db_a" 'qr_image existe como BYTEA nullable' \
    "SELECT (data_type = 'bytea' AND is_nullable = 'YES')::int FROM information_schema.columns WHERE table_schema = 'payments' AND table_name = 'payment_intents' AND column_name = 'qr_image';" '1'
insert_intent "$db_a" 10000000-0000-0000-0000-0000000000a1 30000000-0000-0000-0000-0000000000a1
psql -X -v ON_ERROR_STOP=1 --dbname="$db_a" --command="
    UPDATE payments.payment_intents SET qr_image = decode('89504e470d0a1a0a', 'hex') WHERE id = '10000000-0000-0000-0000-0000000000a1';" >/dev/null
printf 'PASS: una imagen valida se guarda\n'
assert_rejected "$db_a" 'una imagen vacia se rechaza' 'ck_payment_intents_qr_image' \
    "UPDATE payments.payment_intents SET qr_image = ''::bytea WHERE id = '10000000-0000-0000-0000-0000000000a1';"
assert_rejected "$db_a" 'una imagen de mas de 262144 bytes se rechaza' 'ck_payment_intents_qr_image' \
    "UPDATE payments.payment_intents SET qr_image = decode(repeat('ab', 262145), 'hex') WHERE id = '10000000-0000-0000-0000-0000000000a1';"
assert_scalar "$db_a" 'payment_intents sigue sin llaves foraneas' \
    "SELECT count(*) FROM pg_constraint c JOIN pg_class t ON t.oid = c.conrelid JOIN pg_namespace n ON n.oid = t.relnamespace WHERE n.nspname = 'payments' AND t.relname = 'payment_intents' AND c.contype = 'f';" '0'

# ---------- Escenario B: base con datos previos ----------
new_db b; db_b=$NEW_DB
psql -X -v ON_ERROR_STOP=1 --dbname="$db_b" --file="$m2" >/dev/null
psql -X -v ON_ERROR_STOP=1 --dbname="$db_b" --file="$m_unknown" >/dev/null
psql -X -v ON_ERROR_STOP=1 --dbname="$db_b" --file="$qr_payload_migration" >/dev/null
insert_intent "$db_b" 10000000-0000-0000-0000-0000000000b1 30000000-0000-0000-0000-0000000000b1
insert_intent "$db_b" 10000000-0000-0000-0000-0000000000b2 30000000-0000-0000-0000-0000000000b2
psql -X -v ON_ERROR_STOP=1 --dbname="$db_b" --file="$migration" >/dev/null
assert_scalar "$db_b" 'con datos previos: las filas quedan intactas y qr_image es NULL' \
    "SELECT count(*) FROM payments.payment_intents WHERE qr_image IS NULL AND status = 'ISSUED';" '2'

# ---------- Escenario C: reversion y reaplicacion ----------
psql -X -v ON_ERROR_STOP=1 --dbname="$db_b" >/dev/null <<'SQL'
BEGIN;
ALTER TABLE payments.payment_intents DROP CONSTRAINT ck_payment_intents_qr_image;
ALTER TABLE payments.payment_intents DROP COLUMN qr_image;
COMMIT;
SQL
assert_scalar "$db_b" 'tras la reversion no existe qr_image' \
    "SELECT count(*) FROM information_schema.columns WHERE table_schema = 'payments' AND table_name = 'payment_intents' AND column_name = 'qr_image';" '0'
psql -X -v ON_ERROR_STOP=1 --dbname="$db_b" --file="$migration" >/dev/null
printf 'PASS: la migracion se reaplica tras la reversion\n'

printf 'Resultado: todas las comprobaciones de qr_image pasaron.\n'
