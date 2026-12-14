#!/usr/bin/env bash
# Prueba de esquema de V20261213_1130__payments_jobs_status_index.sql (CLINYA-78, B12). Requiere PostgreSQL con
# createdb/dropdb/psql en el PATH (mismo patron que payments_qr_payload_schema_test.sh). Usuario: PGUSER_IT (postgres).
# Escenarios: A) base vacia (M2..B6 + esta): indices y su predicado parcial; B) base con intents y bandeja previos:
# los datos quedan intactos y los jobs usan los indices; C) reversion (solo borra indices) y reaplicacion.
set -euo pipefail

repo_root=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)
dir="$repo_root/clinerya-app/src/main/resources/db/migration"
user=${PGUSER_IT:-postgres}
export PGPASSWORD="${PGPASSWORD_IT:-}"
base=(V20261209_2100__payments_intents_and_fraud_reviews.sql V20261209_2200__payments_pey_webhook_inbox.sql
      V20261212_1100__payments_m_unknown.sql V20261212_1400__payments_m_casos.sql
      V20261213_0900__payments_webhook_dispatch.sql V20261213_1000__payments_intent_qr_payload.sql)
migration="$dir/V20261213_1130__payments_jobs_status_index.sql"
suffix="${BASHPID:-$$}"
dbs=()

cleanup() {
    for db in "${dbs[@]:-}"; do
        [[ -n "$db" ]] && dropdb -U "$user" --if-exists -- "$db" >/dev/null 2>&1 || true
    done
}
trap cleanup EXIT

fail() { printf 'FAIL: %s\n' "$1" >&2; exit 1; }
sql() { psql -X -A -t -U "$user" -v ON_ERROR_STOP=1 --dbname="$1" --command="$2"; }

assert_scalar() {
    local db=$1 description=$2 query=$3 expected=$4 actual
    actual=$(sql "$db" "$query")
    [[ "$actual" == "$expected" ]] || fail "$description (esperado: $expected; obtenido: $actual)"
    printf 'PASS: %s\n' "$description"
}

new_db() {
    NEW_DB="jobs_idx_test_${1}_${suffix}"
    dbs+=("$NEW_DB")
    createdb -U "$user" -- "$NEW_DB"
    for file in "${base[@]}"; do
        psql -X -U "$user" -v ON_ERROR_STOP=1 --dbname="$NEW_DB" --file "$dir/$file" >/dev/null
    done
}

apply() { psql -X -U "$user" -v ON_ERROR_STOP=1 --dbname="$1" --file "$migration" >/dev/null; }

revert() {
    sql "$1" "DROP INDEX payments.idx_pey_webhook_inbox_unparseable;
              DROP INDEX payments.idx_pey_webhook_inbox_intent_ref;
              DROP INDEX payments.idx_payment_intents_stuck_status;" >/dev/null
}

index_count="SELECT count(*) FROM pg_indexes WHERE schemaname = 'payments' AND indexname IN
    ('idx_payment_intents_stuck_status', 'idx_pey_webhook_inbox_intent_ref', 'idx_pey_webhook_inbox_unparseable')"

# ---------- A: base vacia ----------
new_db a; db_a=$NEW_DB
apply "$db_a"
assert_scalar "$db_a" "A: se crean los tres indices" "$index_count" "3"
assert_scalar "$db_a" "A: el indice de intents es parcial sobre los estados vigilados" \
    "SELECT indexdef LIKE '%(status, updated_at)%ASSESSING%ISSUING%UNKNOWN%RISK_PENDING%EXPIRED%CANCELLED%' FROM pg_indexes WHERE indexname = 'idx_payment_intents_stuck_status'" "t"
assert_scalar "$db_a" "A: el indice de la bandeja por intent_ref solo cubre RECEIVED/FAILED" \
    "SELECT indexdef LIKE '%intent_ref IS NOT NULL%RECEIVED%FAILED%' FROM pg_indexes WHERE indexname = 'idx_pey_webhook_inbox_intent_ref'" "t"
assert_scalar "$db_a" "A: el indice de UNPARSEABLE es parcial" \
    "SELECT indexdef LIKE '%UNPARSEABLE%' FROM pg_indexes WHERE indexname = 'idx_pey_webhook_inbox_unparseable'" "t"
assert_scalar "$db_a" "A: la migracion no agrega llaves foraneas" \
    "SELECT count(*) FROM pg_constraint WHERE contype = 'f' AND conrelid IN ('payments.payment_intents'::regclass, 'payments.pey_webhook_inbox'::regclass)" "0"

# ---------- B: datos previos intactos y consultas de los jobs ----------
new_db b; db_b=$NEW_DB
sql "$db_b" "INSERT INTO payments.payment_intents (id, clinic_id, doctor_staff_id, appointment_request_id, patient_id,
        patient_hmac, channel, status, amount_cents, updated_at)
    SELECT gen_random_uuid(), '20000000-0000-0000-0000-000000000001', gen_random_uuid(), gen_random_uuid(), gen_random_uuid(),
        repeat('a', 64), 'QR', 'ISSUING', 15000, now() - interval '1 hour' FROM generate_series(1, 5);
    INSERT INTO payments.pey_webhook_inbox (webhook_id, webhook_timestamp, event_type, transaction_id, charge_id, raw_body,
        status, received_at, intent_ref)
    VALUES ('w1', now(), 'codi.qr.payment_received', 'tx1', 'qr1', '{}', 'RECEIVED', now(), gen_random_uuid());" >/dev/null
apply "$db_b"
assert_scalar "$db_b" "B: los intents previos siguen" "SELECT count(*) FROM payments.payment_intents" "5"
assert_scalar "$db_b" "B: la bandeja previa sigue" "SELECT count(*) FROM payments.pey_webhook_inbox" "1"
assert_scalar "$db_b" "B: la consulta de huerfanos es valida con los indices" \
    "SELECT count(*) FROM payments.payment_intents WHERE status = 'ISSUING' AND updated_at < now() - interval '3 minutes'" "5"

# ---------- C: reversion y reaplicacion ----------
revert "$db_b"
assert_scalar "$db_b" "C: la reversion borra solo los tres indices" "$index_count" "0"
assert_scalar "$db_b" "C: la reversion no toca los datos" "SELECT count(*) FROM payments.payment_intents" "5"
apply "$db_b"
assert_scalar "$db_b" "C: reaplicar deja los tres indices" "$index_count" "3"

printf 'OK: payments_jobs_status_index_schema_test\n'
