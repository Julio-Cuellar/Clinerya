#!/usr/bin/env bash
# Prueba de esquema de V20261214_0900__payments_pey_credentials.sql sobre M1.
# Requiere PostgreSQL con createdb/dropdb/psql en el PATH.
set -euo pipefail

repo_root=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)
migration_dir="$repo_root/clinerya-app/src/main/resources/db/migration"
m1="$migration_dir/V20261212_1110__payments_accounts_deposit_policy.sql"
migration="$migration_dir/V20261214_0900__payments_pey_credentials.sql"
db="pca_pey_credentials_${BASHPID:-$$}"
trap 'dropdb --if-exists -- "$db" >/dev/null' EXIT
createdb -- "$db"

psql -X -v ON_ERROR_STOP=1 --dbname="$db" --file="$m1" >/dev/null
psql -X -v ON_ERROR_STOP=1 --dbname="$db" --file="$migration" >/dev/null

run() { psql -X -v ON_ERROR_STOP=1 --dbname="$db" --command="$1" >/dev/null; }

assert_scalar() {
    local description=$1 query=$2 expected=$3 actual
    actual=$(psql -X -A -t -v ON_ERROR_STOP=1 --dbname="$db" --command="$query")
    if [[ "$actual" != "$expected" ]]; then
        printf 'FAIL: %s (esperado: %s; obtenido: %s)\n' "$description" "$expected" "$actual" >&2
        exit 1
    fi
    printf 'PASS: %s\n' "$description"
}

assert_rejected() {
    local description=$1 expected=$2 sql=$3 output
    if output=$(run "$sql" 2>&1); then
        printf 'FAIL: %s (se esperaba rechazo)\n' "$description" >&2
        exit 1
    fi
    if [[ "$output" != *"\"$expected\""* ]]; then
        printf 'FAIL: %s (se esperaba la restriccion %s)\n' "$description" "$expected" >&2
        exit 1
    fi
    printf 'PASS: %s\n' "$description"
}

table=payments.clinic_pey_credentials
clinic1=20000000-0000-0000-0000-000000000001
clinic2=20000000-0000-0000-0000-000000000002
clinic3=20000000-0000-0000-0000-000000000003
clinic4=20000000-0000-0000-0000-000000000004

assert_scalar 'existe la tabla de credenciales' "SELECT (to_regclass('$table') IS NOT NULL)::int;" '1'
run "INSERT INTO $table (clinic_id, webhook_key) VALUES ('$clinic1', repeat('a', 32)), ('$clinic2', repeat('b', 32));"
assert_scalar 'se permiten varias huellas nulas y se aplican los defaults' \
    "SELECT count(*) FROM $table WHERE api_key_fingerprint IS NULL AND version = 0 AND created_at IS NOT NULL AND updated_at IS NOT NULL;" '2'
assert_scalar 'la huella tiene un indice unico parcial' \
    "SELECT count(*) FROM pg_index WHERE indexrelid = 'payments.ux_clinic_pey_credentials_fingerprint'::regclass AND indisunique AND pg_get_expr(indpred, indrelid) = '(api_key_fingerprint IS NOT NULL)';" '1'
assert_rejected 'la clave de URL no se comparte entre clinicas' 'ux_clinic_pey_credentials_webhook_key' \
    "INSERT INTO $table (clinic_id, webhook_key) VALUES ('$clinic3', repeat('a', 32));"
assert_rejected 'se rechaza una clave de URL de 31 caracteres' 'ck_clinic_pey_credentials_webhook_key_len' \
    "INSERT INTO $table (clinic_id, webhook_key) VALUES ('$clinic3', repeat('c', 31));"
assert_rejected 'se rechaza la API key cifrada sin huella' 'ck_clinic_pey_credentials_api_key_pair' \
    "INSERT INTO $table (clinic_id, webhook_key, api_key_enc) VALUES ('$clinic3', repeat('c', 32), 'cifrado_de_prueba');"
assert_rejected 'se rechaza la huella sin API key cifrada' 'ck_clinic_pey_credentials_api_key_pair' \
    "INSERT INTO $table (clinic_id, webhook_key, api_key_fingerprint) VALUES ('$clinic3', repeat('c', 32), repeat('d', 64));"
run "INSERT INTO $table (clinic_id, webhook_key, api_key_enc, api_key_fingerprint)
     VALUES ('$clinic3', repeat('c', 32), 'cifrado_de_prueba', repeat('d', 64));"
assert_rejected 'se rechaza una huella repetida entre clinicas' 'ux_clinic_pey_credentials_fingerprint' \
    "INSERT INTO $table (clinic_id, webhook_key, api_key_enc, api_key_fingerprint)
     VALUES ('$clinic4', repeat('e', 32), 'otro_cifrado_de_prueba', repeat('d', 64));"
assert_scalar 'la tabla de credenciales carece de llaves foraneas' \
    "SELECT count(*) FROM pg_constraint WHERE conrelid = '$table'::regclass AND contype = 'f';" '0'

printf 'Resultado: todas las comprobaciones de credenciales Pey pasaron.\n'
