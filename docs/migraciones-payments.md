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

## M-unknown · `V20261212_1100__payments_m_unknown` (CLINYA-2, plan v4.19 §4 y §5)

**Objetivo:** habilitar los estados `UNKNOWN` y `CLOSED` del intent, garantizar un solo intent vivo por solicitud, deduplicar comandos ya consumidos y registrar el evento origen del intent. Va antes de B6 (fase 0).

### Objetos

| Objeto | Para qué |
|---|---|
| `ck_payment_intents_status` (reemplazado) | Agrega `UNKNOWN` y `CLOSED` a los 9 estados de M2 (11 en total, los de §4). |
| `ux_payment_intents_live_request` (único parcial sobre `appointment_request_id`) | Un solo intent vivo por solicitud: todo estado salvo `ISSUE_FAILED` y `CLOSED`. `EXPIRED`, `CANCELLED`, `REVIEW_REQUIRED`, `UNKNOWN` y `PAID` siguen bloqueando; solo `ISSUE_FAILED` y `CLOSED` permiten un intent nuevo. |
| `payment_intents.source_event_id` `UUID` nullable + `ux_payment_intents_source_event` (único) | `eventId` de `request.resolved` que originó el intent. Nullable porque las filas anteriores no lo tienen; los `NULL` no chocan entre sí. |
| `payment_intents.patient_hmac_kid` `VARCHAR(50)` nullable + `ck_payment_intents_patient_hmac_kid` | Versión de la llave HMAC con que se calculó `patient_hmac` (formato `[A-Za-z0-9._-]{1,50}`). Nullable: las filas anteriores no la registraron y no se inventa un valor. |
| `payments.consumed_commands(command_id PK, outcome, request_id, reason, created_at)` | Un comando o evento rechazado no inserta intent, así que `source_event_id` no lo deduplica: el rechazo y la creación insertan aquí, en la misma TX que el outbox. Un replay lee el mismo `outcome` y nunca crea el intent rechazado. `outcome` es un código en mayúsculas (`^[A-Z][A-Z0-9_]*$`, p. ej. `REJECTED_EXPIRED`); `reason` es texto corto sin PII. Sin FK (regla 1.6). |
| `idx_consumed_commands_request` | Consulta por solicitud. |

### Orden y dependencias

Depende de M2 (`V20261209_2100`). No toca tablas de otros módulos.

### Compatibilidad y precondición

Es aditiva salvo el `CHECK` (solo se amplía). El índice único de intent vivo se crea tras una comprobación: si alguna solicitud ya tuviera más de un intent vivo, la migración se detiene con el mensaje `M-unknown: N solicitud(es) tienen mas de un intent vivo`, sin cambios parciales (Flyway ejecuta el script en una transacción). Ningún código escribe aún en `payment_intents`, así que no se espera ese caso.

### Reversión

```sql
BEGIN;
DROP TABLE payments.consumed_commands;
DROP INDEX payments.ux_payment_intents_live_request;
DROP INDEX payments.ux_payment_intents_source_event;
ALTER TABLE payments.payment_intents DROP COLUMN patient_hmac_kid;
ALTER TABLE payments.payment_intents DROP COLUMN source_event_id;
ALTER TABLE payments.payment_intents DROP CONSTRAINT ck_payment_intents_status;
ALTER TABLE payments.payment_intents ADD CONSTRAINT ck_payment_intents_status CHECK (status IN (
    'ASSESSING', 'ISSUING', 'ISSUED', 'ISSUE_FAILED', 'RISK_PENDING',
    'PAID', 'REVIEW_REQUIRED', 'EXPIRED', 'CANCELLED'));
DELETE FROM flyway_schema_history WHERE version = '20261212.1100';
COMMIT;
```
Antes hay que migrar o borrar los intents en `UNKNOWN` o `CLOSED` (el `CHECK` anterior los rechaza) y se pierde el registro de comandos consumidos. Con cobros reales se exporta antes y la reversión requiere autorización aparte.

### Pruebas

`tools/migrations/payments_m_unknown_schema_test.sh` (necesita PostgreSQL con `createdb`, `dropdb` y `psql`): A) base vacía con M2 y M-unknown: estados aceptados y rechazados, un solo intent vivo y qué estados liberan la solicitud, `source_event_id` único, `patient_hmac_kid`, `consumed_commands` (replay, formato de `outcome`, sin FK); B) base con datos de M2: las filas se conservan; C) precondición con dos intents vivos; D) reversión y reaplicación. La tabla de transiciones legales del dominio está en `PaymentIntentTransitions` (`clinerya-payments-domain`, paquete `intent`) con pruebas por tabla.

**Evidencia:** el entorno de esta ejecución no tiene PostgreSQL, Docker ni Flyway, así que el script de esquema **no se ejecutó**; solo se comprobó su sintaxis con `bash -n` y `tools/migrations/check_migrations.py`. Debe correrse en un entorno con PostgreSQL antes de integrar.

## M1 · `V20261212_1110__payments_accounts_deposit_policy` (CLINYA-56, B2)

**Objetivo:** guardar la cuenta de Pey de cada clínica y su política de anticipo, de donde sale el monto que cotiza `quoteDeposit` (el LLM nunca aporta el monto, I2).

### Objetos

| Objeto | Para qué |
|---|---|
| `payments.clinic_pey_accounts` (`clinic_id` PK) | Una cuenta de Pey por clínica: `pey_account_ref`, `cash_bank_account_id` (cuenta bancaria CoDi de Accounting, `NOT NULL`; B10 lo envía para no cargar a «Bancos» genérico), `api_key_ref` (referencia al almacén de secretos, nullable; **nunca la llave**), `active`, `version`. |
| `ux_clinic_pey_accounts_pey_account` (único) | Una cuenta de Pey pertenece a una sola clínica. |
| `payments.deposit_policies` (`clinic_id` PK) | Política por clínica: `enabled` (por defecto `FALSE` = sin anticipo), `mode` (`FIXED` o `PERCENT`), `fixed_amount_cents` (`BIGINT`, > 0) o `percent_basis_points` (1 a 10 000), y `qr_ttl_seconds` (> 0). Cada modo lleva solo su dato. |

`clinic_id` y `cash_bank_account_id` son ids de correlación, sin FK (regla 1.6). Los límites que **no** son columnas, porque no están verificados (Q-L3, Q-L4) y deben poder cambiar sin migración: el límite CoDi vigente (`app.payments.codi.max-charge-cents`, centavos) y la vigencia máxima del QR en Pey (`app.payments.pey.max-qr-ttl-seconds`). Sin ambas propiedades `DepositPolicyService` no se crea (fail-closed); un valor no positivo detiene el arranque. `qr_ttl_seconds` se valida contra el máximo de Pey al guardar (`DepositPolicyService.configure`) y de nuevo al cotizar.

### Reglas de `quoteDeposit(clinicId, serviceTotalCents)`

Sin política o política desactivada: sin anticipo (no exige cuenta). `FIXED`: el monto, acotado al total del servicio. `PERCENT`: `total × pb / 10 000` redondeado a la mitad hacia arriba al centavo; si da 0 centavos, sin anticipo. Con anticipo y sin cuenta de Pey activa: error `PeyAccountNotConfiguredException`. Monto mayor que el límite CoDi: decisión `EXCEEDS_CODI_LIMIT` (no se emite; la alternativa la define quien llama, Q-L3).

### Orden y dependencias

Independiente de M2/M3/M-unknown (no referencia sus tablas); comparte el esquema `payments` (`CREATE SCHEMA IF NOT EXISTS`).

### Compatibilidad

Aditiva: solo crea dos tablas nuevas; ningún código existente las usa.

### Reversión

```sql
BEGIN;
DROP TABLE payments.deposit_policies;
DROP TABLE payments.clinic_pey_accounts;
DELETE FROM flyway_schema_history WHERE version = '20261212.1110';
COMMIT;
```
Se pierde la configuración por clínica; con clínicas ya configuradas se exporta antes.

### Pruebas

`tools/migrations/payments_m1_schema_test.sh` (necesita PostgreSQL con `createdb`, `dropdb` y `psql`): A) base vacía (restricciones, unicidad, defaults, sin FK ni columnas de secretos); B) base con datos de payments (M2 + M-unknown); C) reversión y reaplicación. Adaptadores: `JdbcClinicPeyAccountRepository` y `JdbcDepositPolicyRepository`; `DepositPolicyAndAccountIT` corre contra PostgreSQL real si se define `PAYMENTS_IT_JDBC_URL`.

**Evidencia:** igual que M-unknown, el script de esquema y el `*IT` **no se ejecutaron** (el entorno no tiene PostgreSQL ni Docker). Las pruebas unitarias del dominio y de los adaptadores (sin base de datos) sí corrieron en verde.

## M-casos · `V20261212_1400__payments_m_casos` (CLINYA-75 B14 y CLINYA-77 B11)

**Objetivo:** guardar cada transacción liquidada en un ledger que nunca se actualiza, abrir un caso de revisión por transacción y tipo (con bitácora y disposición contable) y registrar los reembolsos manuales con un tope contra el cobro. Plan v4.19: §4, §5 (M-casos), E2, E3, F-06, F-09, D-3, D-6.

### Objetos

| Objeto | Para qué |
|---|---|
| `payments.payment_transactions` (`transaction_id` PK) | Ledger **append-only**: `intent_id`, `clinic_id`, `charge_id`, `amount_cents` (`BIGINT`, ≥ 0), `currency`, `paid_at` (`TIMESTAMPTZ`), `transaction_class` (`PRIMARY`/`DUPLICATE`/`LATE`), `source` (`WEBHOOK`/`BACKFILL_INTENT`/`REPROCESS_INBOX`). `ux_payment_transactions_primary_intent`: a lo sumo una `PRIMARY` por intent (E2). |
| `payments.payment_review_cases` | Caso (tipo, `intent_id`, `transaction_id` nullable, nota, `accounting_disposition`, estado `OPEN`/`RESOLVED`). Único por `(transaction_id, case_type)` y, sin transacción, por `(intent_id, case_type)`. `CHECK`: un caso `RESOLVED` exige fecha, nota y, si tiene transacción, disposición contable. |
| `payments.payment_review_case_log` | Bitácora append-only de cada caso (acción, actor, rol, estados, nota). |
| `payments.payment_refunds` | Reembolso fuera del ledger: `refund_id`, llave idempotente única, `transaction_id`, centavos, moneda, fecha, referencia externa (obligatoria al completar), actor y resultado (`REQUESTED`/`COMPLETED`/`FAILED`). |
| `payments.payment_refund_history` | Historial de estados de cada reembolso. |

Las FK son internas al módulo (como `fraud_reviews → payment_intents`); no hay FK hacia otros módulos (regla 1.6). Sin PII (I9): las notas las escribe un administrador y no deben llevar datos personales del paciente.

### Decisiones

* **Ledger sin trigger.** El repositorio no usa triggers ni reglas en ninguna migración, así que «nunca se actualiza» se garantiza por diseño: `PaymentLedgerPort` no tiene operación de actualización ni borrado y `JdbcPaymentLedgerTest` verifica que el adaptador solo emite `INSERT`/`SELECT`. Si se quiere defensa en la base, basta un trigger `BEFORE UPDATE OR DELETE` en una migración posterior (decisión del Líder).
* **Unicidad de casos por `(transaction_id, case_type)`**, no solo por transacción: así la primaria puede tener, en distintos momentos, un caso `FRAUD_*` y luego `SLOT_LOST` (override D5 seguido de un fallo de booking) sin chocar. Un replay del mismo evento nunca reabre ni duplica un caso.
* **Backfill.** Al aplicar la migración se copian a `payment_transactions` las transacciones primarias de `payment_intents` con cobro completo (`pey_transaction_id`, `pey_charge_id`, `paid_amount_cents`, `paid_at`). Es idempotente (`ON CONFLICT DO NOTHING`); las filas con cobro incompleto no se copian y las lista `tools/migrations/payments_m_casos_check.sql`.
* **Reproceso de la bandeja M3 (las transacciones recibidas antes de B14, incluidas las secundarias de Gate 1).** No es SQL: lo hace `LedgerReprocessService`, que pasa cada transacción por `HardConflictService` (misma clasificación y casos que en línea) y es idempotente. Se enciende con `app.payments.ledger.reprocess-on-startup=true` (apagado por defecto; `app.payments.ledger.reprocess-max-rows`, 10 000 por defecto) o se invoca el bean. Ignora las filas `DUPLICATE` de la bandeja (re-notificación de la misma transacción, F-09); `paidAt` y moneda se leen del cuerpo en rutas **provisionales** (`/data/paidAt`, `/data/currency`) y, si faltan, la fila se reporta y no se inventa. Tipos de evento de pago liquidado: `app.payments.pey.settled-event-types` (por defecto `payment.completed`, provisional).
* **Verificación de Gate-P.** `psql --dbname=<base> --file=tools/migrations/payments_m_casos_check.sql` devuelve una fila por comprobación (transacciones de intent o de bandeja sin ledger, duplicadas/tardías sin caso, `REVIEW_REQUIRED` sin caso, reembolsos que exceden el cobro); `pending` debe ser 0.

### Compatibilidad y orden

Aditiva: tablas nuevas; solo lee `payment_intents`. Requiere M2 y M-unknown. Los intents ya en `REVIEW_REQUIRED` reciben su caso formal por `ReviewCaseService.openMissingFormalCases` (B11, F-06).

### Reversión

```sql
BEGIN;
DROP TABLE payments.payment_refund_history;
DROP TABLE payments.payment_refunds;
DROP TABLE payments.payment_review_case_log;
DROP TABLE payments.payment_review_cases;
DROP TABLE payments.payment_transactions;
DELETE FROM flyway_schema_history WHERE version = '20261212.1400';
COMMIT;
```
Se pierden el ledger, los casos y los reembolsos: con cobros reales se exporta antes y requiere autorización aparte.

### Pruebas

`tools/migrations/payments_m_casos_schema_test.sh` (necesita PostgreSQL con `createdb`, `dropdb` y `psql`): A) base vacía (unicidad del ledger y de la primaria, casos, bitácora, reembolsos, sin FK entre módulos); B) base con datos de M2: backfill y su idempotencia, y el script de verificación; C) reversión y reaplicación. `PaymentCasesIT` corre contra PostgreSQL real si se define `PAYMENTS_IT_JDBC_URL`.

**Evidencia:** el entorno de esta ejecución no tiene PostgreSQL, Docker ni Flyway: el script de esquema y el `*IT` **no se ejecutaron** (solo `bash -n` y `tools/migrations/check_migrations.py`). El SQL de la migración no se ha ejecutado nunca: correrlos antes de integrar. Las pruebas unitarias de dominio y adaptadores (sin base) corrieron en verde.

## B8 · `V20261213_0900__payments_webhook_dispatch` (CLINYA-67)

**Objetivo:** que B8 vincule cada webhook de la bandeja con su intent y lo procese en una sola transacción (D-5). Plan v4.19: §3, §4 (UNKNOWN → RISK_PENDING por referencia), E-5.

| Columna / objeto (`payments.pey_webhook_inbox`) | Para qué |
|---|---|
| `intent_ref UUID` | `metadata.externalMetadata.intentId` del cuerpo (lo que Payments mandó al emitir). Resuelve un intent `UNKNOWN`, que no guardó el cobro. Nulo si falta o no es UUID. |
| `paid_at TIMESTAMPTZ` | `datePaid` de Pey (segundos) normalizado. La elegibilidad temporal se decide con él. |
| `payment_intent_id UUID` | Intent al que B8 vinculó la fila; `ck_pey_webhook_inbox_processed_link` (`NOT VALID`) lo exige cuando `status = 'PROCESSED'`. Sin FK (id de correlación interno). |
| `idx_pey_webhook_inbox_charge` | Señal `previousWebhooksForIntent` del antifraude. |

Aditiva; las filas anteriores quedan con las columnas nuevas en `NULL` (B8 las lee: sin `paid_at` van a revisión, nunca se inventa). **Reversión:** ver la cabecera del archivo. **Pruebas:** `tools/migrations/payments_webhook_dispatch_schema_test.sh` (A base vacía, B filas anteriores, C reversión y reaplicación; ejecutado contra PostgreSQL real) y `tools/migrations/payments_b8_b9_it.sh` (`PaymentWebhookPipelineIT`).

## B12 · `V20261213_1130__payments_jobs_status_index` (CLINYA-78)

**Objetivo:** que cada ejecución de los jobs de expiración y conciliación (cada minuto, con lotes) lea solo lo atascado. Solo índices; no cambia columnas, datos ni restricciones. Plan v4.19: §4 (filas que nombran a B12), E3, D-7, I12.

| Índice | Para qué |
|---|---|
| `idx_payment_intents_stuck_status` (`status, updated_at`, parcial: `ASSESSING`, `ISSUING`, `UNKNOWN`, `RISK_PENDING`, `EXPIRED`, `CANCELLED`) | candidatos huérfanos / sin `completed` / sin webhook / por cerrar. `ISSUED` ya tiene `idx_payment_intents_issued_expiry` (M2). |
| `idx_pey_webhook_inbox_intent_ref` (`intent_ref`, parcial `RECEIVED`/`FAILED`) | la prueba «no hay fila `RECEIVED`/`FAILED` para ese cobro» mira también el metadato del intent (un `UNKNOWN` no guardó el cobro). |
| `idx_pey_webhook_inbox_unparseable` (`received_at`, parcial `UNPARSEABLE`) | buscar si alguna fila ilegible menciona un cobro. |

**Reversión** (solo borra índices): ver la cabecera del archivo. **Pruebas:** `tools/migrations/payments_jobs_status_index_schema_test.sh` (A base vacía, B datos previos, C reversión y reaplicación) y `tools/migrations/payments_b12_jobs_it.sh` (`JdbcPaymentJobsStoreIT` y `PaymentJobsFlowIT` contra PostgreSQL real; Pey siempre es un doble).
