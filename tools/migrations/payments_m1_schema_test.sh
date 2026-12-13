#!/usr/bin/env bash
# Prueba de esquema de M1 (V20261212_1110__payments_accounts_deposit_policy.sql). Requiere PostgreSQL
# con createdb/dropdb/psql en el PATH (mismo patron que payments_m2_schema_test.sh).
# Escenarios: A) M1 y actualizacion de cuentas por F1; B) base con datos previos de payments
# (M2 + M-unknown); C) reversion y reaplicacion de M1.
set -euo pipefail

repo_root=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)
migration_dir="$repo_root/clinerya-app/src/main/resources/db/migration"
m2="$migration_dir/V20261209_2100__payments_intents_and_fraud_reviews.sql"
m_unknown="$migration_dir/V20261212_1100__payments_m_unknown.sql"
migration="$migration_dir/V20261212_1110__payments_accounts_deposit_policy.sql"
credentials_migration="$migration_dir/V20261214_0900__payments_pey_credentials.sql"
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
    NEW_DB="pca_m1_${1}_${suffix}"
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

run() { psql -X -v ON_ERROR_STOP=1 --dbname="$1" --command="$2" >/dev/null; }

clinic=20000000-0000-0000-0000-000000000001
clinic2=20000000-0000-0000-0000-000000000002
bank=a0000000-0000-0000-0000-000000000001

# ---------- Escenario A: base vacia ----------
new_db a; db_a=$NEW_DB
psql -X -v ON_ERROR_STOP=1 --dbname="$db_a" --file="$migration" >/dev/null

run "$db_a" "INSERT INTO payments.clinic_pey_accounts (clinic_id, pey_account_ref, cash_bank_account_id)
             VALUES ('$clinic', 'acct_1', '$bank');"
printf 'PASS: cuenta valida aceptada\n'
psql -X -v ON_ERROR_STOP=1 --dbname="$db_a" --file="$credentials_migration" >/dev/null
assert_scalar "$db_a" 'F1 conserva la cuenta previa' \
    "SELECT count(*) FROM payments.clinic_pey_accounts WHERE clinic_id = '$clinic' AND pey_account_ref = 'acct_1' AND cash_bank_account_id = '$bank';" '1'
assert_scalar "$db_a" 'active vale TRUE por defecto' \
    "SELECT active::int FROM payments.clinic_pey_accounts WHERE clinic_id = '$clinic';" '1'
assert_rejected "$db_a" 'una clinica no puede tener dos cuentas' 'clinic_pey_accounts_pkey' \
    "INSERT INTO payments.clinic_pey_accounts (clinic_id, pey_account_ref, cash_bank_account_id) VALUES ('$clinic', 'acct_2', '$bank');"
assert_rejected "$db_a" 'una cuenta de Pey no puede pertenecer a dos clinicas' 'ux_clinic_pey_accounts_pey_account' \
    "INSERT INTO payments.clinic_pey_accounts (clinic_id, pey_account_ref, cash_bank_account_id) VALUES ('$clinic2', 'acct_1', '$bank');"
assert_rejected "$db_a" 'cash_bank_account_id es obligatorio' 'cash_bank_account_id' \
    "INSERT INTO payments.clinic_pey_accounts (clinic_id, pey_account_ref) VALUES ('$clinic2', 'acct_9');"
assert_rejected "$db_a" 'pey_account_ref con espacios en los extremos se rechaza' 'ck_clinic_pey_accounts_account_ref' \
    "INSERT INTO payments.clinic_pey_accounts (clinic_id, pey_account_ref, cash_bank_account_id) VALUES ('$clinic2', ' acct', '$bank');"
assert_rejected "$db_a" 'pey_account_ref vacio se rechaza' 'ck_clinic_pey_accounts_account_ref' \
    "INSERT INTO payments.clinic_pey_accounts (clinic_id, pey_account_ref, cash_bank_account_id) VALUES ('$clinic2', '', '$bank');"
assert_rejected "$db_a" 'pey_account_ref de solo espacios se rechaza' 'ck_clinic_pey_accounts_account_ref' \
    "INSERT INTO payments.clinic_pey_accounts (clinic_id, pey_account_ref, cash_bank_account_id) VALUES ('$clinic2', '   ', '$bank');"
run "$db_a" "INSERT INTO payments.clinic_pey_accounts (clinic_id, pey_account_ref, cash_bank_account_id)
             VALUES ('$clinic2', NULL, '$bank');"
printf 'PASS: pey_account_ref nulo se acepta\n'
assert_scalar "$db_a" 'F1 retira la columna api_key_ref' \
    "SELECT count(*) FROM information_schema.columns WHERE table_schema = 'payments' AND table_name = 'clinic_pey_accounts' AND column_name = 'api_key_ref';" '0'

run "$db_a" "INSERT INTO payments.deposit_policies (clinic_id, enabled, mode, fixed_amount_cents, qr_ttl_seconds)
             VALUES ('$clinic', TRUE, 'FIXED', 1, 1800);"
printf 'PASS: politica FIXED de 1 centavo aceptada\n'
run "$db_a" "INSERT INTO payments.deposit_policies (clinic_id, mode, percent_basis_points, qr_ttl_seconds)
             VALUES ('$clinic2', 'PERCENT', 10000, 600);"
printf 'PASS: politica PERCENT del 100 por ciento aceptada (enabled=FALSE por defecto)\n'
assert_scalar "$db_a" 'enabled vale FALSE por defecto (sin anticipo)' \
    "SELECT enabled::int FROM payments.deposit_policies WHERE clinic_id = '$clinic2';" '0'

bad_clinic=20000000-0000-0000-0000-0000000000ff
# Un modo desconocido lo rechazan dos CHECK a la vez; PostgreSQL evalua los CHECK por orden alfabetico y
# reporta el primero que falla (ck_deposit_policies_amount), de modo que ck_deposit_policies_mode no se
# ve en una insercion normal. Se comprueba (1) el rechazo de la fila y (2) el CHECK de modo por si solo,
# quitando el de monto dentro de una transaccion que nunca se confirma (el error aborta el script SQL
# enviado por --command y la conexion se cierra sin COMMIT).
assert_rejected "$db_a" 'modo desconocido se rechaza' 'violates check constraint' \
    "INSERT INTO payments.deposit_policies (clinic_id, mode, fixed_amount_cents, qr_ttl_seconds) VALUES ('$bad_clinic', 'MIXED', 100, 600);"
assert_rejected "$db_a" 'el CHECK de modo rechaza un modo desconocido aunque no exista el de monto' 'ck_deposit_policies_mode' \
    "BEGIN; ALTER TABLE payments.deposit_policies DROP CONSTRAINT ck_deposit_policies_amount;
     INSERT INTO payments.deposit_policies (clinic_id, mode, fixed_amount_cents, qr_ttl_seconds) VALUES ('$bad_clinic', 'MIXED', 100, 600);
     COMMIT;"
assert_scalar "$db_a" 'la comprobacion anterior no dejo cambios (el CHECK de monto sigue existiendo)' \
    "SELECT count(*) FROM pg_constraint WHERE conname = 'ck_deposit_policies_amount' AND conrelid = 'payments.deposit_policies'::regclass;" '1'
assert_rejected "$db_a" 'FIXED con monto 0 se rechaza' 'ck_deposit_policies_amount' \
    "INSERT INTO payments.deposit_policies (clinic_id, mode, fixed_amount_cents, qr_ttl_seconds) VALUES ('$bad_clinic', 'FIXED', 0, 600);"
assert_rejected "$db_a" 'FIXED sin monto se rechaza' 'ck_deposit_policies_amount' \
    "INSERT INTO payments.deposit_policies (clinic_id, mode, qr_ttl_seconds) VALUES ('$bad_clinic', 'FIXED', 600);"
assert_rejected "$db_a" 'FIXED con puntos base se rechaza' 'ck_deposit_policies_amount' \
    "INSERT INTO payments.deposit_policies (clinic_id, mode, fixed_amount_cents, percent_basis_points, qr_ttl_seconds) VALUES ('$bad_clinic', 'FIXED', 100, 500, 600);"
assert_rejected "$db_a" 'PERCENT con 0 puntos base se rechaza' 'ck_deposit_policies_amount' \
    "INSERT INTO payments.deposit_policies (clinic_id, mode, percent_basis_points, qr_ttl_seconds) VALUES ('$bad_clinic', 'PERCENT', 0, 600);"
assert_rejected "$db_a" 'PERCENT con mas de 10000 puntos base se rechaza' 'ck_deposit_policies_amount' \
    "INSERT INTO payments.deposit_policies (clinic_id, mode, percent_basis_points, qr_ttl_seconds) VALUES ('$bad_clinic', 'PERCENT', 10001, 600);"
assert_rejected "$db_a" 'PERCENT con monto fijo se rechaza' 'ck_deposit_policies_amount' \
    "INSERT INTO payments.deposit_policies (clinic_id, mode, fixed_amount_cents, percent_basis_points, qr_ttl_seconds) VALUES ('$bad_clinic', 'PERCENT', 100, 500, 600);"
assert_rejected "$db_a" 'qr_ttl_seconds = 0 se rechaza' 'ck_deposit_policies_qr_ttl' \
    "INSERT INTO payments.deposit_policies (clinic_id, mode, fixed_amount_cents, qr_ttl_seconds) VALUES ('$bad_clinic', 'FIXED', 100, 0);"
assert_rejected "$db_a" 'qr_ttl_seconds es obligatorio' 'qr_ttl_seconds' \
    "INSERT INTO payments.deposit_policies (clinic_id, mode, fixed_amount_cents) VALUES ('$bad_clinic', 'FIXED', 100);"
assert_rejected "$db_a" 'una clinica no puede tener dos politicas' 'deposit_policies_pkey' \
    "INSERT INTO payments.deposit_policies (clinic_id, mode, fixed_amount_cents, qr_ttl_seconds) VALUES ('$clinic', 'FIXED', 100, 600);"

assert_scalar "$db_a" 'M1 no tiene llaves foraneas' \
    "SELECT count(*) FROM pg_constraint c JOIN pg_class t ON t.oid = c.conrelid JOIN pg_namespace n ON n.oid = t.relnamespace WHERE n.nspname = 'payments' AND t.relname IN ('clinic_pey_accounts', 'deposit_policies') AND c.contype = 'f';" '0'
assert_scalar "$db_a" 'M1 no guarda secretos: ninguna columna se llama key, secret ni password' \
    "SELECT count(*) FROM information_schema.columns WHERE table_schema = 'payments' AND table_name IN ('clinic_pey_accounts', 'deposit_policies') AND column_name ~ '(secret|password|^api_key$|^key$)';" '0'

# ---------- Escenario B: base con datos de payments ----------
new_db b; db_b=$NEW_DB
psql -X -v ON_ERROR_STOP=1 --dbname="$db_b" --file="$m2" >/dev/null
psql -X -v ON_ERROR_STOP=1 --dbname="$db_b" --file="$m_unknown" >/dev/null
run "$db_b" "INSERT INTO payments.payment_intents (id, clinic_id, doctor_staff_id, appointment_request_id, patient_id, patient_hmac, channel, status, amount_cents)
             VALUES (gen_random_uuid(), '$clinic', gen_random_uuid(), gen_random_uuid(), gen_random_uuid(), repeat('a', 64), 'QR', 'ISSUED', 15000);"
psql -X -v ON_ERROR_STOP=1 --dbname="$db_b" --file="$migration" >/dev/null
assert_scalar "$db_b" 'con datos previos: el intent existente queda intacto' \
    "SELECT count(*) FROM payments.payment_intents WHERE clinic_id = '$clinic' AND status = 'ISSUED' AND amount_cents = 15000;" '1'
assert_scalar "$db_b" 'con datos previos: las tablas de M1 existen y estan vacias' \
    "SELECT (SELECT count(*) FROM payments.clinic_pey_accounts) + (SELECT count(*) FROM payments.deposit_policies);" '0'

# ---------- Escenario C: reversion y reaplicacion ----------
new_db c; db_c=$NEW_DB
psql -X -v ON_ERROR_STOP=1 --dbname="$db_c" --file="$migration" >/dev/null
psql -X -v ON_ERROR_STOP=1 --dbname="$db_c" >/dev/null <<'SQL'
BEGIN;
DROP TABLE payments.deposit_policies;
DROP TABLE payments.clinic_pey_accounts;
COMMIT;
SQL
assert_scalar "$db_c" 'tras la reversion no existen las tablas de M1' \
    "SELECT (to_regclass('payments.deposit_policies') IS NULL AND to_regclass('payments.clinic_pey_accounts') IS NULL)::int;" '1'
psql -X -v ON_ERROR_STOP=1 --dbname="$db_c" --file="$migration" >/dev/null
printf 'PASS: la migracion se reaplica tras la reversion\n'

printf 'Resultado: todas las comprobaciones de M1 pasaron.\n'
