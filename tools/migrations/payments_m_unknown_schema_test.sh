#!/usr/bin/env bash
# Prueba de esquema de M-unknown (V20261212_1100__payments_m_unknown.sql). Requiere PostgreSQL con
# createdb/dropdb/psql en el PATH y permisos para crear bases (mismo patron que payments_m2_schema_test.sh).
# Escenarios: A) base vacia (M2 + M-unknown); B) base con datos previos de M2; C) precondicion: dos
# intents vivos de una misma solicitud detienen la migracion; D) reversion y reaplicacion.
set -euo pipefail

repo_root=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)
migration_dir="$repo_root/clinerya-app/src/main/resources/db/migration"
m2="$migration_dir/V20261209_2100__payments_intents_and_fraud_reviews.sql"
migration="$migration_dir/V20261212_1100__payments_m_unknown.sql"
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

# Crea una base temporal y deja su nombre en la variable NEW_DB. No se invoca dentro de $(...): un
# subshell perderia el registro en dbs y cleanup no borraria las bases.
new_db() {
    NEW_DB="m_unknown_test_${1}_${suffix}"
    dbs+=("$NEW_DB")
    createdb -- "$NEW_DB"
}

assert_scalar() {
    local db=$1 description=$2 query=$3 expected=$4 actual
    actual=$(psql -X -A -t -v ON_ERROR_STOP=1 --dbname="$db" --command="$query")
    [[ "$actual" == "$expected" ]] || fail "$description (esperado: $expected; obtenido: $actual)"
    printf 'PASS: %s\n' "$description"
}

# Ejecuta SQL que DEBE fallar con la restriccion/indice indicado (o con el texto dado).
assert_rejected() {
    local db=$1 description=$2 expected=$3 sql=$4 output
    if output=$(psql -X -v ON_ERROR_STOP=1 --dbname="$db" --command="$sql" 2>&1); then
        fail "$description (se esperaba rechazo y se acepto)"
    fi
    [[ "$output" == *"$expected"* ]] || fail "$description (rechazo por otra causa: $output)"
    printf 'PASS: %s\n' "$description"
}

insert_intent() { # db id request_id attempt status [source_event_id]
    # source_event_id lo crea M-unknown: solo se nombra la columna cuando se pasa un valor, para poder
    # sembrar datos en bases que solo tienen M2 (escenarios B y C).
    local columns="" values=""
    if [[ -n "${6:-}" ]]; then
        columns=", source_event_id"
        values=", '$6'"
    fi
    psql -X -v ON_ERROR_STOP=1 --dbname="$1" --command="
        INSERT INTO payments.payment_intents (id, clinic_id, doctor_staff_id, appointment_request_id,
            patient_id, patient_hmac, channel, status, amount_cents, attempt_number$columns)
        VALUES ('$2', '20000000-0000-0000-0000-000000000001', '50000000-0000-0000-0000-000000000001',
            '$3', '40000000-0000-0000-0000-000000000001', repeat('a', 64), 'QR', '$5', 15000, $4$values);" >/dev/null
}

# ---------- Escenario A: base vacia ----------
new_db a; db_a=$NEW_DB
psql -X -v ON_ERROR_STOP=1 --dbname="$db_a" --file="$m2" >/dev/null
psql -X -v ON_ERROR_STOP=1 --dbname="$db_a" --file="$migration" >/dev/null

for status in ASSESSING ISSUING ISSUED ISSUE_FAILED UNKNOWN RISK_PENDING REVIEW_REQUIRED EXPIRED CANCELLED CLOSED; do
    psql -X -v ON_ERROR_STOP=1 --dbname="$db_a" --command="
        INSERT INTO payments.payment_intents (id, clinic_id, doctor_staff_id, appointment_request_id,
            patient_id, patient_hmac, channel, status, amount_cents)
        VALUES (gen_random_uuid(), gen_random_uuid(), gen_random_uuid(), gen_random_uuid(),
            gen_random_uuid(), repeat('a', 64), 'QR', '$status', 15000);" >/dev/null
done
printf 'PASS: el CHECK acepta los estados vivos y terminales, incluidos UNKNOWN y CLOSED\n'

assert_rejected "$db_a" 'el CHECK rechaza un estado desconocido' 'ck_payment_intents_status' \
    "INSERT INTO payments.payment_intents (id, clinic_id, doctor_staff_id, appointment_request_id, patient_id, patient_hmac, channel, status, amount_cents)
     VALUES (gen_random_uuid(), gen_random_uuid(), gen_random_uuid(), gen_random_uuid(), gen_random_uuid(), repeat('a', 64), 'QR', 'PENDING', 1);"

# Un solo intent vivo por solicitud.
req=30000000-0000-0000-0000-0000000000a1
insert_intent "$db_a" 10000000-0000-0000-0000-0000000000a1 "$req" 1 ISSUED
assert_rejected "$db_a" 'un segundo intent vivo de la misma solicitud lo rechaza el indice parcial' 'ux_payment_intents_live_request' \
    "INSERT INTO payments.payment_intents (id, clinic_id, doctor_staff_id, appointment_request_id, patient_id, patient_hmac, channel, status, amount_cents, attempt_number)
     VALUES (gen_random_uuid(), gen_random_uuid(), gen_random_uuid(), '$req', gen_random_uuid(), repeat('a', 64), 'QR', 'ASSESSING', 1, 2);"
for blocking in UNKNOWN EXPIRED CANCELLED REVIEW_REQUIRED PAID; do
    psql -X -v ON_ERROR_STOP=1 --dbname="$db_a" --command="
        UPDATE payments.payment_intents SET status = '$blocking',
            paid_amount_cents = CASE WHEN '$blocking' = 'PAID' THEN 15000 END,
            paid_at = CASE WHEN '$blocking' = 'PAID' THEN now() END
        WHERE id = '10000000-0000-0000-0000-0000000000a1';" >/dev/null
    assert_rejected "$db_a" "$blocking sigue bloqueando un intent nuevo" 'ux_payment_intents_live_request' \
        "INSERT INTO payments.payment_intents (id, clinic_id, doctor_staff_id, appointment_request_id, patient_id, patient_hmac, channel, status, amount_cents, attempt_number)
         VALUES (gen_random_uuid(), gen_random_uuid(), gen_random_uuid(), '$req', gen_random_uuid(), repeat('a', 64), 'QR', 'ASSESSING', 1, 2);"
done
for freeing in ISSUE_FAILED CLOSED; do
    psql -X -v ON_ERROR_STOP=1 --dbname="$db_a" --command="
        UPDATE payments.payment_intents SET status = '$freeing', paid_amount_cents = NULL, paid_at = NULL
        WHERE id = '10000000-0000-0000-0000-0000000000a1';" >/dev/null
    psql -X -v ON_ERROR_STOP=1 --dbname="$db_a" --command="
        INSERT INTO payments.payment_intents (id, clinic_id, doctor_staff_id, appointment_request_id, patient_id, patient_hmac, channel, status, amount_cents, attempt_number)
        VALUES (gen_random_uuid(), gen_random_uuid(), gen_random_uuid(), '$req', gen_random_uuid(), repeat('a', 64), 'QR', 'ASSESSING', 1,
                (SELECT max(attempt_number) + 1 FROM payments.payment_intents WHERE appointment_request_id = '$req'));" >/dev/null
    psql -X -v ON_ERROR_STOP=1 --dbname="$db_a" --command="
        UPDATE payments.payment_intents SET status = 'CLOSED' WHERE appointment_request_id = '$req' AND status = 'ASSESSING';" >/dev/null
    printf 'PASS: %s libera la solicitud para un intent nuevo\n' "$freeing"
done

# source_event_id unico.
insert_intent "$db_a" 10000000-0000-0000-0000-0000000000b1 30000000-0000-0000-0000-0000000000b1 1 ASSESSING 80000000-0000-0000-0000-000000000001
assert_rejected "$db_a" 'el mismo source_event_id no crea dos intents' 'ux_payment_intents_source_event' \
    "INSERT INTO payments.payment_intents (id, clinic_id, doctor_staff_id, appointment_request_id, patient_id, patient_hmac, channel, status, amount_cents, source_event_id)
     VALUES (gen_random_uuid(), gen_random_uuid(), gen_random_uuid(), gen_random_uuid(), gen_random_uuid(), repeat('a', 64), 'QR', 'ISSUE_FAILED', 1, '80000000-0000-0000-0000-000000000001');"
assert_scalar "$db_a" 'varias filas sin source_event_id (NULL) conviven' \
    "SELECT (count(*) > 1)::int FROM payments.payment_intents WHERE source_event_id IS NULL;" '1'

# patient_hmac_kid.
assert_scalar "$db_a" 'patient_hmac_kid existe como VARCHAR(50) nullable' \
    "SELECT (data_type = 'character varying' AND character_maximum_length = 50 AND is_nullable = 'YES')::int FROM information_schema.columns WHERE table_schema = 'payments' AND table_name = 'payment_intents' AND column_name = 'patient_hmac_kid';" '1'
assert_rejected "$db_a" 'patient_hmac_kid con formato invalido se rechaza' 'ck_payment_intents_patient_hmac_kid' \
    "UPDATE payments.payment_intents SET patient_hmac_kid = 'kid con espacios' WHERE id = '10000000-0000-0000-0000-0000000000b1';"
psql -X -v ON_ERROR_STOP=1 --dbname="$db_a" --command="UPDATE payments.payment_intents SET patient_hmac_kid = 'k-2026.12' WHERE id = '10000000-0000-0000-0000-0000000000b1';" >/dev/null
printf 'PASS: patient_hmac_kid valido aceptado\n'

# consumed_commands.
psql -X -v ON_ERROR_STOP=1 --dbname="$db_a" --command="
    INSERT INTO payments.consumed_commands (command_id, outcome, request_id, reason)
    VALUES ('90000000-0000-0000-0000-000000000001', 'REJECTED_EXPIRED', '30000000-0000-0000-0000-0000000000c1', 'REQUEST_EXPIRED');" >/dev/null
printf 'PASS: consumed_commands acepta un rechazo con reason\n'
assert_rejected "$db_a" 'un command_id repetido se rechaza (replay)' 'consumed_commands_pkey' \
    "INSERT INTO payments.consumed_commands (command_id, outcome, request_id) VALUES ('90000000-0000-0000-0000-000000000001', 'CREATED', gen_random_uuid());"
assert_rejected "$db_a" 'outcome en minusculas o con texto libre se rechaza' 'ck_consumed_commands_outcome' \
    "INSERT INTO payments.consumed_commands (command_id, outcome, request_id) VALUES (gen_random_uuid(), 'rechazado por paciente Juan', gen_random_uuid());"
assert_rejected "$db_a" 'request_id es obligatorio' 'request_id' \
    "INSERT INTO payments.consumed_commands (command_id, outcome) VALUES (gen_random_uuid(), 'CREATED');"
assert_scalar "$db_a" 'consumed_commands no tiene llaves foraneas' \
    "SELECT count(*) FROM pg_constraint c JOIN pg_class t ON t.oid = c.conrelid JOIN pg_namespace n ON n.oid = t.relnamespace WHERE n.nspname = 'payments' AND t.relname = 'consumed_commands' AND c.contype = 'f';" '0'
assert_scalar "$db_a" 'payment_intents sigue sin llaves foraneas' \
    "SELECT count(*) FROM pg_constraint c JOIN pg_class t ON t.oid = c.conrelid JOIN pg_namespace n ON n.oid = t.relnamespace WHERE n.nspname = 'payments' AND t.relname = 'payment_intents' AND c.contype = 'f';" '0'

# ---------- Escenario B: base con datos de M2 ----------
new_db b; db_b=$NEW_DB
psql -X -v ON_ERROR_STOP=1 --dbname="$db_b" --file="$m2" >/dev/null
insert_intent "$db_b" 10000000-0000-0000-0000-0000000000d1 30000000-0000-0000-0000-0000000000d1 1 ISSUE_FAILED
insert_intent "$db_b" 10000000-0000-0000-0000-0000000000d2 30000000-0000-0000-0000-0000000000d1 2 ISSUED
insert_intent "$db_b" 10000000-0000-0000-0000-0000000000d3 30000000-0000-0000-0000-0000000000d2 1 EXPIRED
psql -X -v ON_ERROR_STOP=1 --dbname="$db_b" --file="$migration" >/dev/null
assert_scalar "$db_b" 'con datos previos: las 3 filas quedan intactas, con source_event_id y patient_hmac_kid NULL' \
    "SELECT count(*) FROM payments.payment_intents WHERE source_event_id IS NULL AND patient_hmac_kid IS NULL;" '3'
assert_scalar "$db_b" 'con datos previos: el estado de cada fila se conserva' \
    "SELECT string_agg(status, ',' ORDER BY id) FROM payments.payment_intents;" 'ISSUE_FAILED,ISSUED,EXPIRED'

# ---------- Escenario C: precondicion ----------
new_db c; db_c=$NEW_DB
psql -X -v ON_ERROR_STOP=1 --dbname="$db_c" --file="$m2" >/dev/null
insert_intent "$db_c" 10000000-0000-0000-0000-0000000000e1 30000000-0000-0000-0000-0000000000e1 1 ISSUED
insert_intent "$db_c" 10000000-0000-0000-0000-0000000000e2 30000000-0000-0000-0000-0000000000e1 2 ASSESSING
if output=$(psql -X -v ON_ERROR_STOP=1 --dbname="$db_c" --file="$migration" 2>&1); then
    fail 'la precondicion debia detener la migracion con dos intents vivos de una solicitud'
fi
[[ "$output" == *'mas de un intent vivo'* ]] || fail "la precondicion fallo con otro mensaje: $output"
printf 'PASS: dos intents vivos de una solicitud detienen la migracion con un mensaje claro\n'

# ---------- Escenario D: reversion y reaplicacion ----------
new_db d; db_d=$NEW_DB
psql -X -v ON_ERROR_STOP=1 --dbname="$db_d" --file="$m2" >/dev/null
psql -X -v ON_ERROR_STOP=1 --dbname="$db_d" --file="$migration" >/dev/null
psql -X -v ON_ERROR_STOP=1 --dbname="$db_d" >/dev/null <<'SQL'
BEGIN;
DROP TABLE payments.consumed_commands;
DROP INDEX payments.ux_payment_intents_live_request;
DROP INDEX payments.ux_payment_intents_source_event;
ALTER TABLE payments.payment_intents DROP COLUMN patient_hmac_kid;
ALTER TABLE payments.payment_intents DROP COLUMN source_event_id;
ALTER TABLE payments.payment_intents DROP CONSTRAINT ck_payment_intents_status;
ALTER TABLE payments.payment_intents ADD CONSTRAINT ck_payment_intents_status CHECK (status IN (
    'ASSESSING', 'ISSUING', 'ISSUED', 'ISSUE_FAILED', 'RISK_PENDING',
    'PAID', 'REVIEW_REQUIRED', 'EXPIRED', 'CANCELLED'));
COMMIT;
SQL
assert_scalar "$db_d" 'tras la reversion no existen consumed_commands ni source_event_id' \
    "SELECT (to_regclass('payments.consumed_commands') IS NULL AND NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = 'payments' AND table_name = 'payment_intents' AND column_name IN ('source_event_id', 'patient_hmac_kid')))::int;" '1'
psql -X -v ON_ERROR_STOP=1 --dbname="$db_d" --file="$migration" >/dev/null
printf 'PASS: la migracion se reaplica tras la reversion\n'

printf 'Resultado: todas las comprobaciones de M-unknown pasaron.\n'
