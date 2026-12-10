# Migraciones del módulo de pagos (`payments`)

Documentación y evidencia que piden las reglas 1.7 y 1.7.1 de «Reglas del proyecto y arquitectura modular de Clinerya» (Confluence). Las migraciones nuevas usan versión por marca de tiempo `V<AAAAMMDD>_<HHMM>__nombre.sql` (`tools/migrations/check_migrations.py`).

**Propietario:** módulo `payments` (esquema `payments`). Ninguna tabla tiene llaves foráneas hacia otros módulos (regla 1.6). `clinic_id`, `appointment_request_id`, `hold_id` y `patient_id` son identificadores de correlación. La única llave foránea es interna del módulo: `fraud_reviews.payment_intent_id` apunta a `payment_intents.id`.

## M2 · `V20261209_2100__payments_intents_and_fraud_reviews` (CLINYA-58, B4)

**Objetivo:** guardar los intentos de cobro CoDi (`payment_intents`) y cada evaluación del servicio antifraude (`fraud_reviews`). Es la cabeza de la ruta crítica del cobro real: B7 (webhook) y B6 (emisión) escriben aquí.

**Contratos:** los nombres, montos y valores siguen los contratos antifraude v1.0 (CLINYA-51, `docs/contracts/antifraud` en la rama `CLINYA-51-contratos-antifraude`):
- montos enteros en centavos;
- moneda `MXN`;
- `patientHmac` de 64 caracteres hexadecimales en minúsculas;
- decisiones `ALLOW`, `REVIEW` y `BLOCK`, con puntaje de 0 a 100;
- etapas `PRE_QR` y `POST_WEBHOOK`.

### Objetos

| Objeto | Para qué |
|---|---|
| Esquema `payments` | Esquema propio del módulo. |
| `payments.payment_intents` | Un intento de cobro (push o QR) del anticipo de una solicitud de cita. Un reintento es una fila nueva con `attempt_number + 1`. Tiene `version` para el bloqueo optimista. |
| `ux_payment_intents_request_attempt` (único) | Un solo intent por `(appointment_request_id, attempt_number)`: el listener de `request.resolved` (B6) es idempotente. |
| `ux_payment_intents_pey_charge` / `ux_payment_intents_pey_transaction` (únicos parciales) | El cobro y la transacción de Pey identifican a un solo intent (conciliación del webhook, B7). |
| `idx_payment_intents_patient_created`, `idx_payment_intents_clinic_created` | Señales del antifraude: actividad por paciente (24 h, 7 d, 30 d) y por clínica (10 min). |
| `idx_payment_intents_issued_expiry` (parcial, `status = 'ISSUED'`) | Job de vencimiento (B12). |
| `payments.fraud_reviews` | Bitácora de cada evaluación: por qué se emitió, se bloqueó o se pagó un cobro. |
| `ux_fraud_reviews_pre_qr_request` (único parcial, `stage = 'PRE_QR'`) | Una respuesta PRE_QR por `request_id`. |
| `ux_fraud_reviews_post_webhook_correlation` (único parcial, `stage = 'POST_WEBHOOK'`) | Un resultado `completed` por evento `requested` (`correlation_event_id`). |
| `idx_fraud_reviews_intent` | Historial de evaluaciones de un intent. |

### Restricciones `CHECK`

- **`payment_intents`:**
  - `channel` es `PUSH` o `QR`;
  - `status` es uno de `ASSESSING`, `ISSUING`, `ISSUED`, `ISSUE_FAILED`, `RISK_PENDING`, `PAID`, `REVIEW_REQUIRED`, `EXPIRED` o `CANCELLED`;
  - `amount_cents > 0` (se permite 1 centavo, fixture D1);
  - `currency = 'MXN'`;
  - `attempt_number >= 1` y `max_reissues >= 0`;
  - formato del HMAC;
  - un intent `PAID` debe tener `paid_amount_cents` y `paid_at`.
- **`fraud_reviews`:**
  - `stage`, `decision` y `score` entre 0 y 100;
  - `PRE_QR` lleva `request_id` y no lleva `correlation_event_id`; `POST_WEBHOOK` es al revés.

Para agregar un estado nuevo al intent hace falta una migración nueva que reemplace `ck_payment_intents_status`.

### Orden y dependencias

No depende de extensiones (los ids los genera la aplicación) ni de tablas de otros módulos. Se aplica después de V81, por versión.

### Compatibilidad

Es aditiva: solo crea un esquema y dos tablas nuevas. El código actual no las usa, así que no cambia ningún comportamiento.

### Reversión

```sql
BEGIN;
DROP TABLE payments.fraud_reviews;
DROP TABLE payments.payment_intents;
DROP SCHEMA payments;          -- solo si quedó vacío (M3 y siguientes también viven aquí)
DELETE FROM flyway_schema_history WHERE version = '20261209.2100';
COMMIT;
```

Borra los cobros y las evaluaciones guardados. En un entorno con cobros reales se exportan antes, y la reversión requiere autorización aparte.

### Evidencia (9 dic 2026)

Se ejecutó con **Flyway 11.7.2** (plugin Maven, con `outOfOrder=true` y `baselineOnMigrate=true` como en `application.yml`) sobre **PostgreSQL 16.15**, en un clúster temporal creado solo para la prueba y eliminado al terminar. No se tocó ninguna base de desarrollo.

| Escenario | Resultado |
|---|---|
| A. Base vacía, todas las migraciones | 77 de 77 aplicadas; existen `payments.payment_intents` y `payments.fraud_reviews`; `validate` válido. |
| B. Base con datos: migrada hasta V81, con 50 filas en `billing.stripe_webhook_events` y 20 en `billing.event_outbox`, y luego M2 | M2 aplicada; los datos quedan intactos (50 y 20 filas); `validate` válido. |
| C. Restricciones (14 inserts) | Los válidos entran, incluido el intent de 1 centavo y una evaluación de cada etapa. Los inválidos los rechaza la restricción esperada: los 5 índices únicos o parciales, los 7 `CHECK` y la llave foránea interna. |
| D. Reversión y reaplicación | El script de reversión deja 76 migraciones y ningún esquema `payments`; al volver a migrar quedan 77. |
| `tools/migrations/check_migrations.py --base-ref origin/integraciones-y-pruebas` y sus 14 pruebas | «Migraciones OK» y 14 pruebas en verde. |

### Revisión del DDL

Según el ticket, **Osmar** (dueño del servicio antifraude) revisa el DDL de `fraud_reviews` en el PR. En particular, que los campos y valores coincidan con `pre-qr-response` y `fraud-assessment-completed` v1.0.

## M3 · `V20261209_2200__payments_pey_webhook_inbox` (CLINYA-60, B7)

**Objetivo:** guardar cada notificación del webhook público de Pey tal como llegó (cuerpo crudo) y los campos mínimos que se leen de ella: tipo, `transactionId`, id del cobro y monto pagado en centavos. Responder 200 depende solo de este INSERT; el procesamiento lo hace B8 después.

**Objetos:**

| Objeto | Para qué |
|---|---|
| `payments.pey_webhook_inbox` | Bandeja de entrada. Su clave primaria es `webhook_id`: un reintento de Pey con el mismo id no se guarda dos veces. |
| `ux_pey_webhook_inbox_transaction` | Índice único parcial sobre `(transaction_id, event_type)` para las filas que no son `DUPLICATE`. Una segunda notificación de la misma transacción con otro `webhook_id` se guarda como `DUPLICATE`, y `duplicate_of` apunta a la original, para que B14 abra el caso. |
| `idx_pey_webhook_inbox_pending` | Índice parcial sobre `status = 'RECEIVED'`: la cola pendiente del despachador (B8). |

**Restricciones `CHECK`:**
- `status` es `RECEIVED`, `UNPARSEABLE`, `DUPLICATE`, `PROCESSED` o `FAILED`;
- el monto pagado es mayor o igual a 0;
- toda fila que no sea `UNPARSEABLE` tiene `transaction_id` y `event_type`.

**Orden y dependencias:** se aplica después de M2 (usa el esquema `payments`). Sin llaves foráneas.

**Compatibilidad:** es aditiva. Solo agrega una tabla.

**Reversión:**
```sql
BEGIN;
DROP TABLE payments.pey_webhook_inbox;
DELETE FROM flyway_schema_history WHERE version = '20261209.2200';
COMMIT;
```
Se pierden las notificaciones guardadas. Con cobros reales se exportan antes.

**Evidencia (9 dic 2026, mismo clúster temporal de PostgreSQL 16.15 y Flyway 11.7.2):**

| Escenario | Resultado |
|---|---|
| Base vacía con M2 y luego M3 | 78 migraciones; `validate` válido. |
| Base con datos (la del escenario B de M2) | M3 aplicada; las filas de billing y de payments quedan intactas; `validate` válido. |
| `JdbcPeyWebhookInboxIT` contra esa base (`PAYMENTS_IT_JDBC_URL=...`) | 3/3: nuevo, reintento y duplicado de transacción con `duplicate_of`; cuerpo crudo intacto; los cuerpos no legibles se guardan una vez por `webhook_id`; con 8 entregas concurrentes de la misma transacción queda exactamente 1 `RECEIVED` y 7 `DUPLICATE`. |
