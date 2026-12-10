# Migraciones del módulo de pagos (`payments`)

Documentación y evidencia que piden las reglas 1.7 y 1.7.1 de «Reglas del proyecto y arquitectura modular de Clinerya» (Confluence). Las migraciones nuevas usan versión por marca de tiempo `V<AAAAMMDD>_<HHMM>__nombre.sql` (`tools/migrations/check_migrations.py`).

**Propietario:** módulo `payments` (esquema `payments`). Ninguna tabla tiene llaves foráneas hacia otros módulos (regla 1.6). `clinic_id`, `doctor_staff_id`, `appointment_request_id`, `hold_id` y `patient_id` son identificadores de correlación. `doctor_staff_id` atribuye la venta al doctor; su módulo propietario conserva la autoridad del dato y Payments no consulta Automation. La única llave foránea es interna del módulo: `fraud_reviews.payment_intent_id` apunta a `payment_intents.id`.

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

### Columnas relevantes

| Tabla | Columna | Tipo y nulabilidad | Uso |
|---|---|---|---|
| `payment_intents` | `clinic_id` | `UUID NOT NULL` | Clínica atribuida a la venta; id de correlación sin FK. |
| `payment_intents` | `doctor_staff_id` | `UUID NOT NULL` | Doctor atribuido a la venta; id de correlación sin FK al módulo propietario. |
| `payment_intents` | `appointment_request_id` | `UUID NOT NULL` | Solicitud de cita correlacionada; sin FK a Automation. |
| `payment_intents` | `hold_id`, `patient_id` | `UUID`, respectivamente nullable y `NOT NULL` | Hold y paciente correlacionados; sin FK entre módulos. |
| `payment_intents` | `amount_cents` | `BIGINT NOT NULL` | Monto positivo en centavos; se admite 1 centavo. |
| `payment_intents` | `patient_hmac` | `CHAR(64) NOT NULL` | HMAC hexadecimal minúsculo de 64 caracteres. |
| `payment_intents` | `failure_reason` | `VARCHAR(100)`, nullable | Texto libre; no tiene `CHECK`. |
| `fraud_reviews` | `payment_intent_id` | `UUID NOT NULL` | Única FK M2, interna a `payment_intents.id`. |

### Restricciones `CHECK`

- **`payment_intents`:**
  - `channel` es `PUSH` o `QR`;
  - `status` es uno de `ASSESSING`, `ISSUING`, `ISSUED`, `ISSUE_FAILED`, `RISK_PENDING`, `PAID`, `REVIEW_REQUIRED`, `EXPIRED` o `CANCELLED`;
  - `amount_cents > 0` (se permite 1 centavo, fixture D1);
  - `currency = 'MXN'`;
  - `attempt_number >= 1` y `max_reissues >= 0`;
  - formato del HMAC;
  - un intent `PAID` debe tener `paid_amount_cents` y `paid_at`.
- `failure_reason` no tiene `CHECK` ni agrega estados. Si un PRE_QR impide emitir, el intent queda en `ISSUE_FAILED` y el texto usado es uno de: `RISK_BLOCKED`, `RISK_REVIEW`, `ANTIFRAUD_TIMEOUT`, `ANTIFRAUD_UNAUTHORIZED` o `ANTIFRAUD_INVALID`.
- **`fraud_reviews`:**
  - `stage`, `decision` y `score` entre 0 y 100;
  - `PRE_QR` lleva `request_id` y no lleva `correlation_event_id`; `POST_WEBHOOK` es al revés.

Para agregar un estado nuevo al intent hace falta una migración nueva que reemplace `ck_payment_intents_status`.

**Casos de revisión:** M2 no crea la tabla de casos de revisión. Se agregará con su propia migración con marca de tiempo en B14 (CLINYA-75).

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

> Los escenarios A a D de arriba se ejecutaron el 9 dic sobre M2 **antes** de agregar `doctor_staff_id`. El ajuste del 10 dic se comprobó con lo siguiente.

### Evidencia del ajuste `doctor_staff_id` (10 dic 2026)

Se ejecutó sobre **PostgreSQL 18.7** en un clúster temporal, creado solo para la prueba. No se tocó ninguna base de desarrollo.

| Comprobación | Resultado |
|---|---|
| `tools/migrations/payments_m2_schema_test.sh` contra M2 **sin** `doctor_staff_id` (RED) | Falla en la primera comprobación: `doctor_staff_id existe como UUID NOT NULL (esperado: 1; obtenido: )`. |
| El mismo script contra M2 **con** `doctor_staff_id` (GREEN) | 8 comprobaciones en verde: columna `UUID NOT NULL` sin FK; insert sin doctor rechazado y con doctor aceptado; 1 centavo aceptado y 0 rechazado; HMAC inválido rechazado; duplicados PRE_QR y POST_WEBHOOK rechazados por sus índices únicos parciales; una sola FK en `fraud_reviews`, interna a `payment_intents`. |
| Base vacía, todas las migraciones en orden de versión (`sort -V`) | 77 de 77 aplicadas sin error; existen `payments.payment_intents` y `payments.fraud_reviews`; `doctor_staff_id` es `uuid`, `NOT NULL`. |
| `tools/migrations/check_migrations.py --base-ref origin/integraciones-y-pruebas` | «Migraciones OK (77 archivos, 1 nuevos).» |

**Escenario B con Flyway (10 dic 2026).** Con **Flyway 11.7.2** (API Java, `outOfOrder=true` y `baselineOnMigrate=true` como en `application.yml`) sobre PostgreSQL 18.7: se migró hasta V81 (76 migraciones, `validate` válido), se insertaron 20 filas en `billing.event_outbox` y luego se aplicaron las migraciones de la rama. `validate` válido, las 20 filas intactas y `payments.payment_intents` con `doctor_staff_id` `NOT NULL`. Las comprobaciones de la cadena completa en base vacía se hicieron con `psql`.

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

**Alcance:** M3 contiene **solo la bandeja**. La tabla de casos de revisión (`DUPLICATE`, `LATE`, `AMOUNT_MISMATCH`, `SLOT_LOST`, `CANCELLED` y `FRAUD_*`) se crea con su propia migración con marca de tiempo en B14 (CLINYA-75). Las filas `UNPARSEABLE` conservan el cuerpo crudo, así que se pueden reprocesar cuando B3 (CLINYA-64) confirme las rutas JSON reales de Pey.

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
