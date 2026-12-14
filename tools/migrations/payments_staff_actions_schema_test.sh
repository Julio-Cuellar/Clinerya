#!/usr/bin/env bash
set -euo pipefail

repo_root=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)
migration="$repo_root/clinerya-app/src/main/resources/db/migration/V20261216_0910__payments_staff_actions.sql"
db_name="dp2a_schema_${BASHPID:-$$}"

createdb -- "$db_name"
trap 'dropdb --if-exists -- "$db_name"' EXIT
psql -X -v ON_ERROR_STOP=1 --dbname="$db_name" <<'SQL'
CREATE SCHEMA payments;
CREATE TABLE payments.payment_intents (id UUID PRIMARY KEY);
SQL
psql -X -v ON_ERROR_STOP=1 --dbname="$db_name" --file="$migration"

psql -X -v ON_ERROR_STOP=1 --dbname="$db_name" <<'SQL'
DO $$
DECLARE
    columns text[];
    clinic uuid := '10000000-0000-0000-0000-000000000001';
    intent uuid := '20000000-0000-0000-0000-000000000001';
    action uuid := '30000000-0000-0000-0000-000000000001';
BEGIN
    INSERT INTO payments.payment_intents (id) VALUES (intent);
    SELECT array_agg(column_name::text ORDER BY ordinal_position) INTO columns
      FROM information_schema.columns WHERE table_schema='payments' AND table_name='payment_staff_actions';
    IF columns IS DISTINCT FROM ARRAY['id','clinic_id','intent_id','kind','idempotency_key','request_hash','actor_user_id',
        'note','confirmed_amount_cents','risk_acknowledged','status','outcome_code','created_at','updated_at'] THEN
        RAISE EXCEPTION 'Columnas inesperadas en acciones de pagos';
    END IF;
    INSERT INTO payments.payment_staff_actions (id, clinic_id, intent_id, kind, idempotency_key, request_hash, actor_user_id,
        note, confirmed_amount_cents, risk_acknowledged, status, created_at, updated_at)
    VALUES (action, clinic, intent, 'RESEND_QR', 'retry_1', repeat('a',64), gen_random_uuid(), 'nota', 12550, false, 'REQUESTED', now(), now());
    BEGIN
        INSERT INTO payments.payment_staff_actions (id, clinic_id, intent_id, kind, idempotency_key, request_hash, actor_user_id,
            risk_acknowledged, status, created_at, updated_at)
        VALUES (gen_random_uuid(), clinic, intent, 'RESEND_QR', 'retry_1', repeat('b',64), gen_random_uuid(), false, 'REQUESTED', now(), now());
        RAISE EXCEPTION 'Aceptó llave duplicada';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    BEGIN
        UPDATE payments.payment_staff_actions SET note=repeat('x',501) WHERE id=action;
        RAISE EXCEPTION 'Aceptó nota mayor a 500';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE payments.payment_staff_actions SET status='UNKNOWN' WHERE id=action;
        RAISE EXCEPTION 'Aceptó estado desconocido';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
END;
$$;
SQL
printf 'PASS: esquema, checks y unicidad de acciones de pagos.\n'
