-- CLINYA-2 (M-casos) · Verificacion de Gate-P: bandeja M3, ledger, casos y reembolsos coinciden y no
-- quedan filas pendientes. SOLO LECTURA. Ejecutar despues de la migracion V20261212_1400 y del
-- reproceso (LedgerReprocessService):
--   psql --dbname=<base> --file=tools/migrations/payments_m_casos_check.sql
-- Cada fila es una comprobacion; Gate-P exige pending = 0 en todas salvo OPEN_CASES (informativa).
-- El tipo de evento de pago liquidado de la bandeja es provisional (Pey no tiene documentacion):
--   psql ... --variable=settled_event_type=<tipo> --file=...
\if :{?settled_event_type}
\else
\set settled_event_type 'payment.completed'
\endif

SELECT 'INTENT_PRIMARY_NOT_IN_LEDGER' AS check_name, count(*) AS pending
FROM payments.payment_intents i
WHERE i.pey_transaction_id IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM payments.payment_transactions t WHERE t.transaction_id = i.pey_transaction_id)
UNION ALL
SELECT 'INBOX_TRANSACTION_NOT_IN_LEDGER', count(DISTINCT b.transaction_id)
FROM payments.pey_webhook_inbox b
WHERE b.transaction_id IS NOT NULL
  AND b.event_type = :'settled_event_type'
  AND b.status <> 'DUPLICATE'
  AND NOT EXISTS (SELECT 1 FROM payments.payment_transactions t WHERE t.transaction_id = b.transaction_id)
UNION ALL
SELECT 'INBOX_UNPARSEABLE_UNRESOLVED', count(*)
FROM payments.pey_webhook_inbox b
WHERE b.status = 'UNPARSEABLE'
UNION ALL
SELECT 'LEDGER_DUPLICATE_OR_LATE_WITHOUT_CASE', count(*)
FROM payments.payment_transactions t
WHERE t.transaction_class IN ('DUPLICATE', 'LATE')
  AND NOT EXISTS (SELECT 1 FROM payments.payment_review_cases c WHERE c.transaction_id = t.transaction_id)
UNION ALL
SELECT 'REVIEW_REQUIRED_INTENT_WITHOUT_CASE', count(*)
FROM payments.payment_intents i
WHERE i.status = 'REVIEW_REQUIRED'
  AND NOT EXISTS (SELECT 1 FROM payments.payment_review_cases c WHERE c.intent_id = i.id)
UNION ALL
SELECT 'TRANSACTION_REFUNDED_BEYOND_CHARGE', count(*)
FROM payments.payment_transactions t
WHERE (SELECT coalesce(sum(r.amount_cents), 0) FROM payments.payment_refunds r
       WHERE r.transaction_id = t.transaction_id AND r.status <> 'FAILED') > t.amount_cents
UNION ALL
SELECT 'OPEN_CASES (informativa)', count(*)
FROM payments.payment_review_cases WHERE status = 'OPEN';
