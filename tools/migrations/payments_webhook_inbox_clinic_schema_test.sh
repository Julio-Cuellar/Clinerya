#!/usr/bin/env bash
# F3 contra PostgreSQL. Requiere createdb, psql y dropdb. Usa solo una base temporal pca_.
set -euo pipefail

repo_root=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)
migrations="$repo_root/clinerya-app/src/main/resources/db/migration"
migration="$migrations/V20261214_1000__payments_webhook_inbox_clinic.sql"
db="pca_webhook_schema_${BASHPID:-$$}"
clinic="20000000-0000-0000-0000-000000000001"

createdb -- "$db"
trap 'dropdb --if-exists -- "$db"' EXIT

sql() {
    psql -X -A -t -v ON_ERROR_STOP=1 --dbname="$db" "$@"
}

assert_scalar() {
    local description=$1 query=$2 expected=$3 actual
    actual=$(sql --command="$query")
    if [[ "$actual" != "$expected" ]]; then
        printf 'FAIL: %s (esperado: %s; obtenido: %s)\n' "$description" "$expected" "$actual" >&2
        exit 1
    fi
    printf 'PASS: %s\n' "$description"
}

for file in \
    V20261209_2100__payments_intents_and_fraud_reviews.sql \
    V20261209_2200__payments_pey_webhook_inbox.sql \
    V20261212_1100__payments_m_unknown.sql \
    V20261212_1400__payments_m_casos.sql \
    V20261213_0900__payments_webhook_dispatch.sql; do
    sql --file="$migrations/$file" >/dev/null
done
sql --command="
    INSERT INTO payments.pey_webhook_inbox
        (webhook_id, webhook_timestamp, event_type, transaction_id, raw_body, status)
    VALUES ('msg_old', now(), 'payment.completed', 'tx_old', '{}', 'RECEIVED');" >/dev/null

sql --file="$migration" >/dev/null
assert_scalar 'clinic_id admite UUID y NULL' \
    "SELECT data_type || ':' || is_nullable FROM information_schema.columns
     WHERE table_schema = 'payments' AND table_name = 'pey_webhook_inbox' AND column_name = 'clinic_id';" 'uuid:YES'
assert_scalar 'la fila histórica conserva clinic_id nulo' \
    "SELECT clinic_id IS NULL FROM payments.pey_webhook_inbox WHERE webhook_id = 'msg_old';" 't'
assert_scalar 'existe un índice sobre clinic_id' \
    "SELECT count(*) FROM pg_indexes WHERE schemaname = 'payments' AND tablename = 'pey_webhook_inbox'
     AND indexname = 'idx_pey_webhook_inbox_clinic' AND indexdef LIKE '%(clinic_id)%';" '1'
sql --command="
    INSERT INTO payments.pey_webhook_inbox
        (webhook_id, webhook_timestamp, event_type, transaction_id, raw_body, status, clinic_id)
    VALUES ('msg_clinic', now(), 'payment.completed', 'tx_clinic', '{}', 'RECEIVED', '$clinic');" >/dev/null
assert_scalar 'se guarda una clínica sin FK entre módulos' \
    "SELECT clinic_id FROM payments.pey_webhook_inbox WHERE webhook_id = 'msg_clinic';" "$clinic"

sql --command="
    BEGIN;
    DROP INDEX payments.idx_pey_webhook_inbox_clinic;
    ALTER TABLE payments.pey_webhook_inbox DROP COLUMN clinic_id;
    COMMIT;" >/dev/null
assert_scalar 'la reversión conserva las notificaciones' 'SELECT count(*) FROM payments.pey_webhook_inbox;' '2'
sql --file="$migration" >/dev/null
assert_scalar 'la reaplicación vuelve a admitir una bandeja histórica' \
    'SELECT count(*) FROM payments.pey_webhook_inbox WHERE clinic_id IS NULL;' '2'
