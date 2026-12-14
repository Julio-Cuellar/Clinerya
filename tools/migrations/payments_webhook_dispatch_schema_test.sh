#!/usr/bin/env bash
# Prueba de esquema de B8 (V20261213_0900__payments_webhook_dispatch.sql). Requiere PostgreSQL con
# createdb/dropdb/psql en el PATH y permisos para crear bases (mismo patron que
# payments_m_casos_schema_test.sh). Cadena: M2, M3 (bandeja), M-unknown, M-casos y B8.
# Escenarios: A) base vacia: columnas nuevas, CHECK del vinculo, indice de cobro; B) base con filas
# anteriores de la bandeja (incluida una PROCESSED sin vinculo): la migracion no las toca; C) reversion y
# reaplicacion.
set -euo pipefail

repo_root=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)
migration_dir="$repo_root/clinerya-app/src/main/resources/db/migration"
m2="$migration_dir/V20261209_2100__payments_intents_and_fraud_reviews.sql"
m3="$migration_dir/V20261209_2200__payments_pey_webhook_inbox.sql"
m_unknown="$migration_dir/V20261212_1100__payments_m_unknown.sql"
m_casos="$migration_dir/V20261212_1400__payments_m_casos.sql"
migration="$migration_dir/V20261213_0900__payments_webhook_dispatch.sql"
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

# Crea una base temporal y deja su nombre en NEW_DB (no se invoca dentro de $(...): un subshell perderia
# el registro en dbs y cleanup no borraria las bases).
new_db() {
    NEW_DB="b8_webhook_test_${1}_${suffix}"
    dbs+=("$NEW_DB")
    createdb -- "$NEW_DB"
}

run_sql() { # db sql
    psql -X -v ON_ERROR_STOP=1 --dbname="$1" --command="$2" >/dev/null
}

apply() { # db file
    psql -X -v ON_ERROR_STOP=1 --dbname="$1" --file="$2" >/dev/null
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

insert_row() { # db webhook_id status [extra_columns extra_values]
    run_sql "$1" "
        INSERT INTO payments.pey_webhook_inbox (webhook_id, webhook_timestamp, event_type, transaction_id, charge_id,
            paid_amount_cents, raw_body, status${4:+, $4})
        VALUES ('$2', now(), 'codi.qr.payment_received', 'tx_$2', 'chg_$2', 15000, '{}', '$3'${5:+, $5});"
}

chain() { # db: M2 + M3 + M-unknown + M-casos
    apply "$1" "$m2"; apply "$1" "$m3"; apply "$1" "$m_unknown"; apply "$1" "$m_casos"
}

# ---------- Escenario A: base vacia ----------
new_db a; db_a=$NEW_DB
chain "$db_a"
apply "$db_a" "$migration"
assert_scalar "$db_a" 'la bandeja tiene intent_ref, paid_at y payment_intent_id' \
    "SELECT count(*) FROM information_schema.columns WHERE table_schema = 'payments' AND table_name = 'pey_webhook_inbox' AND column_name IN ('intent_ref', 'paid_at', 'payment_intent_id');" '3'
insert_row "$db_a" a1 RECEIVED "intent_ref, paid_at" "gen_random_uuid(), now()"
printf 'PASS: una fila RECEIVED con intent_ref y paid_at se acepta\n'
assert_rejected "$db_a" 'una fila PROCESSED exige el vinculo con el intent' 'ck_pey_webhook_inbox_processed_link' \
    "UPDATE payments.pey_webhook_inbox SET status = 'PROCESSED' WHERE webhook_id = 'a1';"
run_sql "$db_a" "UPDATE payments.pey_webhook_inbox SET status = 'PROCESSED', payment_intent_id = gen_random_uuid(), processed_at = now() WHERE webhook_id = 'a1';"
printf 'PASS: PROCESSED con vinculo se acepta\n'
assert_rejected "$db_a" 'intent_ref solo admite UUID' 'invalid input syntax for type uuid' \
    "UPDATE payments.pey_webhook_inbox SET intent_ref = 'no-es-uuid' WHERE webhook_id = 'a1';"
assert_scalar "$db_a" 'existe el indice por cobro' \
    "SELECT count(*) FROM pg_indexes WHERE schemaname = 'payments' AND indexname = 'idx_pey_webhook_inbox_charge';" '1'
assert_scalar "$db_a" 'las columnas nuevas no tienen llave foranea (regla 1.6)' \
    "SELECT count(*) FROM pg_constraint c JOIN pg_class t ON t.oid = c.conrelid JOIN pg_namespace n ON n.oid = t.relnamespace WHERE n.nspname = 'payments' AND t.relname = 'pey_webhook_inbox' AND c.contype = 'f';" '0'

# ---------- Escenario B: base con filas anteriores ----------
new_db b; db_b=$NEW_DB
chain "$db_b"
insert_row "$db_b" b1 RECEIVED
insert_row "$db_b" b2 FAILED
# Una fila PROCESSED sin vinculo (imposible hoy, pero la migracion no debe fallar ni reescribirla).
insert_row "$db_b" b3 PROCESSED
apply "$db_b" "$migration"
assert_scalar "$db_b" 'las filas anteriores se conservan con las columnas nuevas en NULL' \
    "SELECT count(*) FROM payments.pey_webhook_inbox WHERE intent_ref IS NULL AND paid_at IS NULL AND payment_intent_id IS NULL;" '3'
assert_rejected "$db_b" 'el CHECK NOT VALID si rige para las filas nuevas' 'ck_pey_webhook_inbox_processed_link' \
    "INSERT INTO payments.pey_webhook_inbox (webhook_id, webhook_timestamp, event_type, transaction_id, raw_body, status)
     VALUES ('b9', now(), 'codi.qr.payment_received', 'tx_b9', '{}', 'PROCESSED');"

# ---------- Escenario C: reversion y reaplicacion ----------
new_db c; db_c=$NEW_DB
chain "$db_c"
apply "$db_c" "$migration"
psql -X -v ON_ERROR_STOP=1 --dbname="$db_c" >/dev/null <<'SQL'
BEGIN;
DROP INDEX payments.idx_pey_webhook_inbox_charge;
ALTER TABLE payments.pey_webhook_inbox DROP CONSTRAINT ck_pey_webhook_inbox_processed_link;
ALTER TABLE payments.pey_webhook_inbox DROP COLUMN payment_intent_id;
ALTER TABLE payments.pey_webhook_inbox DROP COLUMN paid_at;
ALTER TABLE payments.pey_webhook_inbox DROP COLUMN intent_ref;
COMMIT;
SQL
assert_scalar "$db_c" 'tras la reversion no existen las columnas nuevas' \
    "SELECT count(*) FROM information_schema.columns WHERE table_schema = 'payments' AND table_name = 'pey_webhook_inbox' AND column_name IN ('intent_ref', 'paid_at', 'payment_intent_id');" '0'
apply "$db_c" "$migration"
printf 'PASS: la migracion se reaplica tras la reversion\n'

printf 'Resultado: todas las comprobaciones de B8 (bandeja) pasaron.\n'
