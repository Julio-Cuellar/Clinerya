#!/usr/bin/env bash
# Prueba de esquema de M-casos (V20261212_1400__payments_m_casos.sql). Requiere PostgreSQL con
# createdb/dropdb/psql en el PATH y permisos para crear bases (mismo patron que
# payments_m_unknown_schema_test.sh). Prerrequisitos de la cadena: M2, M3 (payments.pey_webhook_inbox,
# que lee payments_m_casos_check.sql), M-unknown y despues M-casos. Escenarios: A) base vacia (M2 + M3 +
# M-unknown + M-casos): ledger, casos, bitacora y reembolsos; B) base con datos de M2: backfill de transacciones primarias,
# idempotente; C) reversion y reaplicacion. Verificado contra PostgreSQL real (ver
# docs/planes/ejecucion/CLINYA-2-fix-schema-scripts.md).
set -euo pipefail

repo_root=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)
migration_dir="$repo_root/clinerya-app/src/main/resources/db/migration"
m2="$migration_dir/V20261209_2100__payments_intents_and_fraud_reviews.sql"
m3="$migration_dir/V20261209_2200__payments_pey_webhook_inbox.sql"
m_unknown="$migration_dir/V20261212_1100__payments_m_unknown.sql"
migration="$migration_dir/V20261212_1400__payments_m_casos.sql"
check_script="$repo_root/tools/migrations/payments_m_casos_check.sql"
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
    NEW_DB="m_casos_test_${1}_${suffix}"
    dbs+=("$NEW_DB")
    createdb -- "$NEW_DB"
}

run_sql() { # db sql
    psql -X -v ON_ERROR_STOP=1 --dbname="$1" --command="$2" >/dev/null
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

insert_intent() { # db id request_id attempt status [tx charge amount paid_at]
    local tx=${6:-NULL} charge=${7:-NULL} amount=${8:-NULL} paid=${9:-NULL}
    [[ "$tx" != NULL ]] && tx="'$tx'"
    [[ "$charge" != NULL ]] && charge="'$charge'"
    [[ "$paid" != NULL ]] && paid="'$paid'"
    run_sql "$1" "
        INSERT INTO payments.payment_intents (id, clinic_id, doctor_staff_id, appointment_request_id,
            patient_id, patient_hmac, channel, status, amount_cents, attempt_number,
            pey_transaction_id, pey_charge_id, paid_amount_cents, paid_at)
        VALUES ('$2', '20000000-0000-0000-0000-000000000001', '50000000-0000-0000-0000-000000000001',
            '$3', '40000000-0000-0000-0000-000000000001', repeat('a', 64), 'QR', '$5', 15000, $4,
            $tx, $charge, $amount, $paid);"
}

insert_tx() { # db tx intent class
    run_sql "$1" "
        INSERT INTO payments.payment_transactions (transaction_id, intent_id, clinic_id, charge_id, amount_cents,
            currency, paid_at, transaction_class, source)
        VALUES ('$2', '$3', '20000000-0000-0000-0000-000000000001', 'chg_x', 15000, 'MXN', now(), '$4', 'WEBHOOK');"
}

I1=10000000-0000-0000-0000-0000000000a1
I2=10000000-0000-0000-0000-0000000000a2

# ---------- Escenario A: base vacia ----------
new_db a; db_a=$NEW_DB
psql -X -v ON_ERROR_STOP=1 --dbname="$db_a" --file="$m2" >/dev/null
psql -X -v ON_ERROR_STOP=1 --dbname="$db_a" --file="$m3" >/dev/null
psql -X -v ON_ERROR_STOP=1 --dbname="$db_a" --file="$m_unknown" >/dev/null
psql -X -v ON_ERROR_STOP=1 --dbname="$db_a" --file="$migration" >/dev/null
insert_intent "$db_a" "$I1" 30000000-0000-0000-0000-0000000000a1 1 ISSUED
insert_intent "$db_a" "$I2" 30000000-0000-0000-0000-0000000000a2 1 ISSUED

# Ledger: transaction_id unico, una sola PRIMARY por intent, DUPLICATE/LATE en cualquier cantidad.
insert_tx "$db_a" tx_1 "$I1" PRIMARY
printf 'PASS: el ledger acepta una transaccion PRIMARY\n'
assert_rejected "$db_a" 'el mismo transaction_id no se inserta dos veces' 'payment_transactions_pkey' \
    "INSERT INTO payments.payment_transactions (transaction_id, intent_id, clinic_id, charge_id, amount_cents, currency, paid_at, transaction_class, source)
     VALUES ('tx_1', '$I2', gen_random_uuid(), 'c', 1, 'MXN', now(), 'LATE', 'WEBHOOK');"
assert_rejected "$db_a" 'un intent no admite dos PRIMARY' 'ux_payment_transactions_primary_intent' \
    "INSERT INTO payments.payment_transactions (transaction_id, intent_id, clinic_id, charge_id, amount_cents, currency, paid_at, transaction_class, source)
     VALUES ('tx_2', '$I1', gen_random_uuid(), 'c', 1, 'MXN', now(), 'PRIMARY', 'WEBHOOK');"
insert_tx "$db_a" tx_2 "$I1" DUPLICATE
insert_tx "$db_a" tx_3 "$I1" LATE
printf 'PASS: varias DUPLICATE/LATE conviven con la PRIMARY\n'
assert_rejected "$db_a" 'una clase desconocida se rechaza' 'ck_payment_transactions_class' \
    "INSERT INTO payments.payment_transactions (transaction_id, intent_id, clinic_id, charge_id, amount_cents, currency, paid_at, transaction_class, source)
     VALUES ('tx_9', '$I2', gen_random_uuid(), 'c', 1, 'MXN', now(), 'PRIMERA', 'WEBHOOK');"
assert_rejected "$db_a" 'un monto negativo se rechaza' 'ck_payment_transactions_amount' \
    "INSERT INTO payments.payment_transactions (transaction_id, intent_id, clinic_id, charge_id, amount_cents, currency, paid_at, transaction_class, source)
     VALUES ('tx_9', '$I2', gen_random_uuid(), 'c', -1, 'MXN', now(), 'LATE', 'WEBHOOK');"
assert_rejected "$db_a" 'una moneda en minusculas se rechaza' 'ck_payment_transactions_currency' \
    "INSERT INTO payments.payment_transactions (transaction_id, intent_id, clinic_id, charge_id, amount_cents, currency, paid_at, transaction_class, source)
     VALUES ('tx_9', '$I2', gen_random_uuid(), 'c', 1, 'mxn', now(), 'LATE', 'WEBHOOK');"
assert_rejected "$db_a" 'una transaccion de un intent inexistente se rechaza (FK interna)' 'payment_transactions_intent_id_fkey' \
    "INSERT INTO payments.payment_transactions (transaction_id, intent_id, clinic_id, charge_id, amount_cents, currency, paid_at, transaction_class, source)
     VALUES ('tx_9', gen_random_uuid(), gen_random_uuid(), 'c', 1, 'MXN', now(), 'LATE', 'WEBHOOK');"

# Casos: unicidad por transaccion y tipo; por intent y tipo cuando no hay transaccion.
run_sql "$db_a" "INSERT INTO payments.payment_review_cases (id, clinic_id, intent_id, transaction_id, case_type)
    VALUES ('c0000000-0000-0000-0000-000000000001', gen_random_uuid(), '$I1', 'tx_2', 'DUPLICATE');"
assert_rejected "$db_a" 'un segundo caso del mismo tipo para la misma transaccion se rechaza' 'ux_payment_review_cases_transaction' \
    "INSERT INTO payments.payment_review_cases (id, clinic_id, intent_id, transaction_id, case_type)
     VALUES (gen_random_uuid(), gen_random_uuid(), '$I1', 'tx_2', 'DUPLICATE');"
run_sql "$db_a" "INSERT INTO payments.payment_review_cases (id, clinic_id, intent_id, transaction_id, case_type)
    VALUES (gen_random_uuid(), gen_random_uuid(), '$I1', 'tx_2', 'SLOT_LOST');"
printf 'PASS: otro tipo de caso sobre la misma transaccion es distinto\n'
run_sql "$db_a" "INSERT INTO payments.payment_review_cases (id, clinic_id, intent_id, case_type)
    VALUES (gen_random_uuid(), gen_random_uuid(), '$I2', 'FRAUD_TIMEOUT');"
assert_rejected "$db_a" 'sin transaccion, un segundo caso del mismo tipo por intent se rechaza' 'ux_payment_review_cases_intent_type' \
    "INSERT INTO payments.payment_review_cases (id, clinic_id, intent_id, case_type)
     VALUES (gen_random_uuid(), gen_random_uuid(), '$I2', 'FRAUD_TIMEOUT');"
assert_rejected "$db_a" 'un tipo con minusculas o texto libre se rechaza' 'ck_payment_review_cases_type' \
    "INSERT INTO payments.payment_review_cases (id, clinic_id, intent_id, case_type)
     VALUES (gen_random_uuid(), gen_random_uuid(), '$I2', 'caso raro con espacios');"
assert_rejected "$db_a" 'un caso con transaccion no se resuelve sin disposicion contable' 'ck_payment_review_cases_resolved' \
    "UPDATE payments.payment_review_cases SET status = 'RESOLVED', resolved_at = now(), resolution_note = 'ok'
     WHERE id = 'c0000000-0000-0000-0000-000000000001';"
assert_rejected "$db_a" 'resolver exige nota y fecha' 'ck_payment_review_cases_resolved' \
    "UPDATE payments.payment_review_cases SET status = 'RESOLVED', accounting_disposition = 'REFUND'
     WHERE id = 'c0000000-0000-0000-0000-000000000001';"
run_sql "$db_a" "UPDATE payments.payment_review_cases SET status = 'RESOLVED', accounting_disposition = 'REFUND',
    resolved_at = now(), resolution_note = 'devuelto' WHERE id = 'c0000000-0000-0000-0000-000000000001';"
printf 'PASS: con disposicion, nota y fecha el caso se resuelve\n'
assert_rejected "$db_a" 'una disposicion desconocida se rechaza' 'ck_payment_review_cases_disposition' \
    "UPDATE payments.payment_review_cases SET accounting_disposition = 'OTRA' WHERE case_type = 'SLOT_LOST';"
run_sql "$db_a" "INSERT INTO payments.payment_review_case_log (case_id, action, actor_role, to_status)
    VALUES ('c0000000-0000-0000-0000-000000000001', 'OPENED', 'SYSTEM', 'OPEN');"
assert_rejected "$db_a" 'la bitacora exige un caso existente' 'payment_review_case_log_case_id_fkey' \
    "INSERT INTO payments.payment_review_case_log (case_id, action) VALUES (gen_random_uuid(), 'OPENED');"

# Reembolsos: llave idempotente unica, referencia al completar, monto positivo.
run_sql "$db_a" "INSERT INTO payments.payment_refunds (refund_id, idempotency_key, transaction_id, amount_cents, currency, refunded_at, actor_staff_id)
    VALUES ('d0000000-0000-0000-0000-000000000001', 'k1', 'tx_2', 5000, 'MXN', now(), gen_random_uuid());"
assert_rejected "$db_a" 'la llave idempotente de un reembolso es unica' 'ux_payment_refunds_idempotency_key' \
    "INSERT INTO payments.payment_refunds (refund_id, idempotency_key, transaction_id, amount_cents, currency, refunded_at, actor_staff_id)
     VALUES (gen_random_uuid(), 'k1', 'tx_2', 1, 'MXN', now(), gen_random_uuid());"
assert_rejected "$db_a" 'un reembolso de 0 centavos se rechaza' 'ck_payment_refunds_amount' \
    "INSERT INTO payments.payment_refunds (refund_id, idempotency_key, transaction_id, amount_cents, currency, refunded_at, actor_staff_id)
     VALUES (gen_random_uuid(), 'k2', 'tx_2', 0, 'MXN', now(), gen_random_uuid());"
assert_rejected "$db_a" 'COMPLETED exige referencia externa' 'ck_payment_refunds_completed' \
    "UPDATE payments.payment_refunds SET status = 'COMPLETED' WHERE refund_id = 'd0000000-0000-0000-0000-000000000001';"
run_sql "$db_a" "INSERT INTO payments.payment_refund_history (refund_id, status) VALUES ('d0000000-0000-0000-0000-000000000001', 'REQUESTED');"
printf 'PASS: el historial del reembolso acepta un renglon\n'
assert_scalar "$db_a" 'las unicas FK de M-casos son internas a payments' \
    "SELECT count(*) FROM pg_constraint c JOIN pg_class t ON t.oid = c.conrelid JOIN pg_namespace n ON n.oid = t.relnamespace JOIN pg_class r ON r.oid = c.confrelid JOIN pg_namespace rn ON rn.oid = r.relnamespace WHERE n.nspname = 'payments' AND t.relname IN ('payment_transactions','payment_review_cases','payment_review_case_log','payment_refunds','payment_refund_history') AND c.contype = 'f' AND rn.nspname <> 'payments';" '0'

# ---------- Escenario B: base con datos previos (backfill) ----------
new_db b; db_b=$NEW_DB
psql -X -v ON_ERROR_STOP=1 --dbname="$db_b" --file="$m2" >/dev/null
psql -X -v ON_ERROR_STOP=1 --dbname="$db_b" --file="$m3" >/dev/null
psql -X -v ON_ERROR_STOP=1 --dbname="$db_b" --file="$m_unknown" >/dev/null
insert_intent "$db_b" 10000000-0000-0000-0000-0000000000b1 30000000-0000-0000-0000-0000000000b1 1 PAID tx_b1 chg_b1 15000 '2026-12-12 10:00:00+00'
insert_intent "$db_b" 10000000-0000-0000-0000-0000000000b2 30000000-0000-0000-0000-0000000000b2 1 RISK_PENDING tx_b2 chg_b2 15000 '2026-12-12 10:05:00+00'
insert_intent "$db_b" 10000000-0000-0000-0000-0000000000b3 30000000-0000-0000-0000-0000000000b3 1 ISSUED
insert_intent "$db_b" 10000000-0000-0000-0000-0000000000b4 30000000-0000-0000-0000-0000000000b4 1 RISK_PENDING tx_b4 chg_b4
psql -X -v ON_ERROR_STOP=1 --dbname="$db_b" --file="$migration" >/dev/null
assert_scalar "$db_b" 'el backfill crea una PRIMARY por intent con cobro completo' \
    "SELECT count(*) FROM payments.payment_transactions WHERE transaction_class = 'PRIMARY' AND source = 'BACKFILL_INTENT';" '2'
assert_scalar "$db_b" 'el backfill copia monto y fecha del intent' \
    "SELECT (amount_cents = 15000 AND paid_at = '2026-12-12 10:00:00+00' AND charge_id = 'chg_b1' AND currency = 'MXN')::int FROM payments.payment_transactions WHERE transaction_id = 'tx_b1';" '1'
assert_scalar "$db_b" 'un intent sin cobro o con cobro incompleto no se copia' \
    "SELECT count(*) FROM payments.payment_transactions WHERE intent_id IN ('10000000-0000-0000-0000-0000000000b3', '10000000-0000-0000-0000-0000000000b4');" '0'
# Repetir el backfill (la parte final de la migracion) no duplica nada.
sed -n '/^INSERT INTO payments.payment_transactions/,$p' "$migration" > "${TMPDIR:-/tmp}/m_casos_backfill_$suffix.sql"
psql -X -v ON_ERROR_STOP=1 --dbname="$db_b" --file="${TMPDIR:-/tmp}/m_casos_backfill_$suffix.sql" >/dev/null
psql -X -v ON_ERROR_STOP=1 --dbname="$db_b" --file="${TMPDIR:-/tmp}/m_casos_backfill_$suffix.sql" >/dev/null
rm -f "${TMPDIR:-/tmp}/m_casos_backfill_$suffix.sql"
assert_scalar "$db_b" 'el backfill es idempotente' "SELECT count(*) FROM payments.payment_transactions;" '2'
check_output=$(psql -X -A -t -F '|' -v ON_ERROR_STOP=1 --dbname="$db_b" --file="$check_script")
[[ "$check_output" == *'INTENT_PRIMARY_NOT_IN_LEDGER|1'* ]] \
    || fail "el script de verificacion debia listar el intent con cobro incompleto ($check_output)"
printf 'PASS: payments_m_casos_check.sql lista el intent con cobro incompleto como pendiente\n'

# ---------- Escenario C: reversion y reaplicacion ----------
new_db c; db_c=$NEW_DB
psql -X -v ON_ERROR_STOP=1 --dbname="$db_c" --file="$m2" >/dev/null
psql -X -v ON_ERROR_STOP=1 --dbname="$db_c" --file="$m3" >/dev/null
psql -X -v ON_ERROR_STOP=1 --dbname="$db_c" --file="$m_unknown" >/dev/null
psql -X -v ON_ERROR_STOP=1 --dbname="$db_c" --file="$migration" >/dev/null
psql -X -v ON_ERROR_STOP=1 --dbname="$db_c" >/dev/null <<'SQL'
BEGIN;
DROP TABLE payments.payment_refund_history;
DROP TABLE payments.payment_refunds;
DROP TABLE payments.payment_review_case_log;
DROP TABLE payments.payment_review_cases;
DROP TABLE payments.payment_transactions;
COMMIT;
SQL
assert_scalar "$db_c" 'tras la reversion no existen las tablas de M-casos' \
    "SELECT (to_regclass('payments.payment_transactions') IS NULL AND to_regclass('payments.payment_review_cases') IS NULL AND to_regclass('payments.payment_refunds') IS NULL)::int;" '1'
psql -X -v ON_ERROR_STOP=1 --dbname="$db_c" --file="$migration" >/dev/null
printf 'PASS: la migracion se reaplica tras la reversion\n'

printf 'Resultado: todas las comprobaciones de M-casos pasaron.\n'
