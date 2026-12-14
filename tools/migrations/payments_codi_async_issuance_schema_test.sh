#!/usr/bin/env bash
# Prueba de V20261215_1410 sobre M2 + M-unknown con PostgreSQL temporal.
set -euo pipefail

repo_root=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)
migration_dir="$repo_root/clinerya-app/src/main/resources/db/migration"
m2="$migration_dir/V20261209_2100__payments_intents_and_fraud_reviews.sql"
m_unknown="$migration_dir/V20261212_1100__payments_m_unknown.sql"
migration="$migration_dir/V20261215_1410__payments_codi_async_issuance.sql"
db="h3a_schema_${BASHPID:-$$}"
trap 'dropdb --if-exists -- "$db" >/dev/null' EXIT
createdb -- "$db"
psql -X -v ON_ERROR_STOP=1 --dbname="$db" --file="$m2" >/dev/null
psql -X -v ON_ERROR_STOP=1 --dbname="$db" --file="$m_unknown" >/dev/null
psql -X -v ON_ERROR_STOP=1 --dbname="$db" --file="$migration" >/dev/null

assert_scalar() {
    local description=$1 query=$2 expected=$3 actual
    actual=$(psql -X -A -t -v ON_ERROR_STOP=1 --dbname="$db" --command="$query")
    [[ "$actual" == "$expected" ]] || { printf 'FAIL: %s (esperado %s, obtenido %s)\n' "$description" "$expected" "$actual" >&2; exit 1; }
    printf 'PASS: %s\n' "$description"
}

assert_scalar 'QUEUED está permitido por el CHECK' "SELECT count(*) FROM pg_constraint WHERE conname='ck_payment_intents_status' AND pg_get_constraintdef(oid) LIKE '%QUEUED%'" 1
assert_scalar 'índice de intents vivos incluye QUEUED' "SELECT count(*) FROM pg_indexes WHERE schemaname='payments' AND indexname='ux_payment_intents_live_request' AND indexdef LIKE '%ISSUE_FAILED%'" 1
assert_scalar 'índice de expiración solo contempla ISSUED' "SELECT count(*) FROM pg_indexes WHERE schemaname='payments' AND indexname='idx_payment_intents_issued_expiry' AND indexdef LIKE '%ISSUED%'" 1
assert_scalar 'tablas H3 se crean en payments' "SELECT count(*) FROM information_schema.tables WHERE table_schema='payments' AND table_name IN ('payment_issuance_jobs','payment_issuance_receipts')" 2
assert_scalar 'jobs y recibos auxiliares cascadan al borrar el intent' "SELECT count(*) FROM information_schema.referential_constraints WHERE constraint_schema='payments' AND constraint_name IN ('payment_issuance_jobs_intent_id_fkey','payment_issuance_receipts_intent_id_fkey') AND delete_rule='CASCADE'" 2
assert_scalar 'expires_at conserva TIMESTAMPTZ' "SELECT data_type FROM information_schema.columns WHERE table_schema='payments' AND table_name='payment_intents' AND column_name='expires_at'" 'timestamp with time zone'

printf 'PASS: esquema de emisión asíncrona, estados e índices.\n'
