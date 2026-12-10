#!/usr/bin/env bash
set -euo pipefail

repo_root=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)
migration="$repo_root/clinerya-app/src/main/resources/db/migration/V20261209_2100__payments_intents_and_fraud_reviews.sql"
db_name="m2_test_schema_${BASHPID:-$$}"

cleanup() {
    dropdb --if-exists -- "$db_name" >/dev/null 2>&1 || true
}
trap cleanup EXIT

fail() {
    printf 'FAIL: %s\n' "$1" >&2
    exit 1
}

assert_scalar() {
    local description=$1
    local query=$2
    local expected=$3
    local actual
    actual=$(psql -X -A -t -v ON_ERROR_STOP=1 --dbname="$db_name" --command="$query")
    [[ "$actual" == "$expected" ]] || fail "$description (esperado: $expected; obtenido: $actual)"
    printf 'PASS: %s\n' "$description"
}

createdb -- "$db_name"
psql -X -v ON_ERROR_STOP=1 --dbname="$db_name" --file="$migration"

assert_scalar \
    'doctor_staff_id existe como UUID NOT NULL' \
    "SELECT (data_type = 'uuid' AND is_nullable = 'NO')::int FROM information_schema.columns WHERE table_schema = 'payments' AND table_name = 'payment_intents' AND column_name = 'doctor_staff_id';" \
    '1'
assert_scalar \
    'payment_intents no tiene llaves foraneas (incluido doctor_staff_id)' \
    "SELECT count(*) FROM pg_constraint c JOIN pg_class t ON t.oid = c.conrelid JOIN pg_namespace n ON n.oid = t.relnamespace WHERE n.nspname = 'payments' AND t.relname = 'payment_intents' AND c.contype = 'f';" \
    '0'

psql -X -v ON_ERROR_STOP=1 --dbname="$db_name" <<'SQL'
DO $$
BEGIN
    INSERT INTO payments.payment_intents (
        id, clinic_id, appointment_request_id, patient_id, patient_hmac,
        channel, status, amount_cents
    ) VALUES (
        '10000000-0000-0000-0000-000000000001',
        '20000000-0000-0000-0000-000000000001',
        '30000000-0000-0000-0000-000000000001',
        '40000000-0000-0000-0000-000000000001', repeat('a', 64),
        'QR', 'ISSUE_FAILED', 1
    );
    RAISE EXCEPTION 'Se esperaba rechazo por omitir doctor_staff_id';
EXCEPTION WHEN not_null_violation THEN
    NULL;
END $$;

INSERT INTO payments.payment_intents (
    id, clinic_id, doctor_staff_id, appointment_request_id, patient_id,
    patient_hmac, channel, status, amount_cents, failure_reason
) VALUES (
    '10000000-0000-0000-0000-000000000002',
    '20000000-0000-0000-0000-000000000001',
    '50000000-0000-0000-0000-000000000001',
    '30000000-0000-0000-0000-000000000002',
    '40000000-0000-0000-0000-000000000001', repeat('a', 64),
    'QR', 'ISSUE_FAILED', 1, 'RISK_BLOCKED'
);

DO $$
BEGIN
    INSERT INTO payments.payment_intents (
        id, clinic_id, doctor_staff_id, appointment_request_id, patient_id,
        patient_hmac, channel, status, amount_cents
    ) VALUES (
        '10000000-0000-0000-0000-000000000003',
        '20000000-0000-0000-0000-000000000001',
        '50000000-0000-0000-0000-000000000001',
        '30000000-0000-0000-0000-000000000003',
        '40000000-0000-0000-0000-000000000001', repeat('a', 64),
        'QR', 'ISSUING', 0
    );
    RAISE EXCEPTION 'Se esperaba rechazo de amount_cents = 0';
EXCEPTION WHEN check_violation THEN
    IF (SELECT count(*) FROM payments.payment_intents
        WHERE id = '10000000-0000-0000-0000-000000000003') <> 0 THEN
        RAISE EXCEPTION 'La fila con monto cero no debio persistir';
    END IF;
END $$;

DO $$
BEGIN
    INSERT INTO payments.payment_intents (
        id, clinic_id, doctor_staff_id, appointment_request_id, patient_id,
        patient_hmac, channel, status, amount_cents
    ) VALUES (
        '10000000-0000-0000-0000-000000000004',
        '20000000-0000-0000-0000-000000000001',
        '50000000-0000-0000-0000-000000000001',
        '30000000-0000-0000-0000-000000000004',
        '40000000-0000-0000-0000-000000000001', 'hmac-invalido',
        'QR', 'ISSUING', 1
    );
    RAISE EXCEPTION 'Se esperaba rechazo de patient_hmac invalido';
EXCEPTION WHEN check_violation THEN
    IF (SELECT count(*) FROM payments.payment_intents
        WHERE id = '10000000-0000-0000-0000-000000000004') <> 0 THEN
        RAISE EXCEPTION 'La fila con patient_hmac invalido no debio persistir';
    END IF;
END $$;

INSERT INTO payments.fraud_reviews (
    id, payment_intent_id, clinic_id, stage, request_id, decision, score,
    policy_version, schema_version, evaluated_at
) VALUES (
    '60000000-0000-0000-0000-000000000001',
    '10000000-0000-0000-0000-000000000002',
    '20000000-0000-0000-0000-000000000001', 'PRE_QR',
    '70000000-0000-0000-0000-000000000001', 'ALLOW', 0,
    'v1', 'v1', now()
);

DO $$
DECLARE
    actual_constraint text;
BEGIN
    INSERT INTO payments.fraud_reviews (
        id, payment_intent_id, clinic_id, stage, request_id, decision, score,
        policy_version, schema_version, evaluated_at
    ) VALUES (
        '60000000-0000-0000-0000-000000000002',
        '10000000-0000-0000-0000-000000000002',
        '20000000-0000-0000-0000-000000000001', 'PRE_QR',
        '70000000-0000-0000-0000-000000000001', 'ALLOW', 0,
        'v1', 'v1', now()
    );
    RAISE EXCEPTION 'Se esperaba rechazo del PRE_QR duplicado';
EXCEPTION WHEN unique_violation THEN
    GET STACKED DIAGNOSTICS actual_constraint = CONSTRAINT_NAME;
    IF actual_constraint <> 'ux_fraud_reviews_pre_qr_request' THEN
        RAISE EXCEPTION 'El duplicado PRE_QR fallo por %, se esperaba ux_fraud_reviews_pre_qr_request', actual_constraint;
    END IF;
END $$;

INSERT INTO payments.fraud_reviews (
    id, payment_intent_id, clinic_id, stage, correlation_event_id, decision,
    score, policy_version, schema_version, evaluated_at
) VALUES (
    '60000000-0000-0000-0000-000000000003',
    '10000000-0000-0000-0000-000000000002',
    '20000000-0000-0000-0000-000000000001', 'POST_WEBHOOK',
    '80000000-0000-0000-0000-000000000001', 'ALLOW', 0,
    'v1', 'v1', now()
);

DO $$
DECLARE
    actual_constraint text;
BEGIN
    INSERT INTO payments.fraud_reviews (
        id, payment_intent_id, clinic_id, stage, correlation_event_id, decision,
        score, policy_version, schema_version, evaluated_at
    ) VALUES (
        '60000000-0000-0000-0000-000000000004',
        '10000000-0000-0000-0000-000000000002',
        '20000000-0000-0000-0000-000000000001', 'POST_WEBHOOK',
        '80000000-0000-0000-0000-000000000001', 'ALLOW', 0,
        'v1', 'v1', now()
    );
    RAISE EXCEPTION 'Se esperaba rechazo del POST_WEBHOOK duplicado';
EXCEPTION WHEN unique_violation THEN
    GET STACKED DIAGNOSTICS actual_constraint = CONSTRAINT_NAME;
    IF actual_constraint <> 'ux_fraud_reviews_post_webhook_correlation' THEN
        RAISE EXCEPTION 'El duplicado POST_WEBHOOK fallo por %, se esperaba ux_fraud_reviews_post_webhook_correlation', actual_constraint;
    END IF;
END $$;
SQL

printf 'PASS: insercion sin doctor_staff_id rechazada; con doctor_staff_id y monto de 1 centavo aceptada\n'
printf 'PASS: amount_cents = 0 rechazado\n'
printf 'PASS: patient_hmac invalido rechazado\n'
printf 'PASS: duplicados PRE_QR y POST_WEBHOOK rechazados por sus indices unicos parciales\n'

assert_scalar \
    'fraud_reviews tiene exactamente una FK y apunta a payments.payment_intents' \
    "SELECT count(*) FROM pg_constraint c JOIN pg_class t ON t.oid = c.conrelid JOIN pg_namespace n ON n.oid = t.relnamespace JOIN pg_class rt ON rt.oid = c.confrelid JOIN pg_namespace rn ON rn.oid = rt.relnamespace WHERE n.nspname = 'payments' AND t.relname = 'fraud_reviews' AND c.contype = 'f' AND rn.nspname = 'payments' AND rt.relname = 'payment_intents';" \
    '1'
assert_scalar \
    'fraud_reviews no tiene FK hacia otros esquemas' \
    "SELECT count(*) FROM pg_constraint c JOIN pg_class t ON t.oid = c.conrelid JOIN pg_namespace n ON n.oid = t.relnamespace JOIN pg_class rt ON rt.oid = c.confrelid JOIN pg_namespace rn ON rn.oid = rt.relnamespace WHERE n.nspname = 'payments' AND t.relname = 'fraud_reviews' AND c.contype = 'f' AND NOT (rn.nspname = 'payments' AND rt.relname = 'payment_intents');" \
    '0'

printf 'Resultado: todas las comprobaciones de M2 pasaron.\n'
