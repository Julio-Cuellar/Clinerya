#!/usr/bin/env bash
# Ejecuta los IT de B12 (JdbcPaymentJobsStoreIT y PaymentJobsFlowIT) contra una base PostgreSQL temporal: la crea,
# aplica las migraciones de payments (M2, M3, M-unknown, M-casos, B8, B6, B12 y F3) y el outbox (V56), corre las pruebas y
# la borra. Requiere createdb/dropdb/psql en el PATH (o el shim de _briefs/pgshim), Maven y Java 21. Variables:
# PGHOST_IT (localhost), PGPORT_IT (5432), PGUSER_IT (postgres), PGPASSWORD_IT (vacio). NUNCA apuntar a una base con
# datos reales: los IT borran tablas. Pey siempre es un doble: no se llama a nada real.
set -euo pipefail

repo_root=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)
dir="$repo_root/clinerya-app/src/main/resources/db/migration"
db="b12_it_${BASHPID:-$$}"
host=${PGHOST_IT:-localhost}; port=${PGPORT_IT:-5432}; user=${PGUSER_IT:-postgres}
export PGPASSWORD="${PGPASSWORD_IT:-}"

cleanup() { dropdb -U "$user" --if-exists -- "$db" >/dev/null 2>&1 || true; }
trap cleanup EXIT

createdb -U "$user" -- "$db"
for file in V20261209_2100__payments_intents_and_fraud_reviews.sql V20261209_2200__payments_pey_webhook_inbox.sql \
            V20261212_1100__payments_m_unknown.sql V20261212_1400__payments_m_casos.sql \
            V20261213_0900__payments_webhook_dispatch.sql V20261213_1000__payments_intent_qr_payload.sql \
            V20261213_1130__payments_jobs_status_index.sql V20261214_1000__payments_webhook_inbox_clinic.sql \
            V56__domain_event_outbox.sql; do
    psql -X -U "$user" -v ON_ERROR_STOP=1 --dbname="$db" --file "$dir/$file" >/dev/null
done

cd "$repo_root"
PAYMENTS_IT_JDBC_URL="jdbc:postgresql://$host:$port/$db" PAYMENTS_IT_JDBC_USER="$user" \
PAYMENTS_IT_JDBC_PASSWORD="${PGPASSWORD_IT:-}" \
    mvn -o test -pl clinerya-payments/clinerya-payments-infra -am \
        -Dtest='JdbcPaymentJobsStoreIT,PaymentJobsFlowIT' -Dsurefire.failIfNoSpecifiedTests=false
