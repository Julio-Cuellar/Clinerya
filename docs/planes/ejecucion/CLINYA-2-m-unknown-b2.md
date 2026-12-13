# Informe de ejecución · rama `CLINYA-2-m-unknown-b2` (Claude C2: M-unknown + B2)

Plan CLINYA-2 v4.19, ola 1. Autorizado por Julio Cuellar (instrucción directa en sesión).

## 1. Tareas completadas y commits

| Parte | Commit | Contenido |
|---|---|---|
| M-unknown | `0da3b5b` | `V20261212_1100__payments_m_unknown.sql`; script `tools/migrations/payments_m_unknown_schema_test.sh`; dominio `...payments.domain.intent` (`PaymentIntentStatus`, `PaymentIntentTransitions`, `IllegalPaymentIntentTransitionException`); sección en `docs/migraciones-payments.md` |
| B2 (CLINYA-56) | el commit que incluye este archivo (`git log -1 -- docs/planes/ejecucion/CLINYA-2-m-unknown-b2.md`) | `V20261212_1110__payments_accounts_deposit_policy.sql`; script `tools/migrations/payments_m1_schema_test.sh`; dominio `...domain.account` y `...domain.policy`; infra (repositorios JDBC y `DepositPolicyConfig`); sección M1 en `docs/migraciones-payments.md`; este informe |

## 2. Pruebas

Comando: `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-payments/clinerya-payments-domain,clinerya-payments/clinerya-payments-infra -am`

- Resultado final: dominio 106 pruebas (38 de core + 68 de payments; 0 fallos), infra 24 pruebas, 0 fallos, BUILD SUCCESS. Nuevas: 43 de transiciones, 5 de cuenta, 7 de política, 2 de límites, 32 del servicio (incluye 9 casos parametrizados de redondeo), 4 + 4 de repositorios JDBC (SQL y mapeo con `JdbcTemplate` simulado), 4 de configuración.
- ROJO (compilación, falta la implementación): M-unknown: `cannot find symbol class PaymentIntentStatus (package com.jclinical.payments.domain.intent)`. B2: `cannot find symbol` de `ClinicPeyAccount`, `DepositPolicy`, `DepositPolicyService`, `JdbcClinicPeyAccountRepository`, etc.
- VERDE: mismas pruebas tras implementar (salida arriba).
- Cobertura (jacoco, ya configurado en el pom padre; instrucciones cubiertas): `PaymentIntentTransitions` 100 %, `PaymentIntentStatus` 100 %, `ClinicPeyAccount` 100 %, `DepositPolicyService` 100 %, `DepositPolicy` 100 % (ramas 22/23), `DepositQuote` 84 % (ramas 6/10), `JdbcDepositPolicyRepository` 97 %, `JdbcClinicPeyAccountRepository` 96 %, `DepositPolicyConfig` 100 %. Supera el 80 % objetivo.
- `python3 tools/migrations/check_migrations.py --base-ref a301363`: «Migraciones OK» (con las dos migraciones nuevas, 84 archivos). Las 14 pruebas del validador (`cd tools/migrations && python3 -m unittest tests.test_check_migrations`): OK.

### Redondeo y reglas probadas (B2)
Centavos y mitad hacia arriba (`3 × 50 % = 1,5 → 2`; `1 × 50 % = 0,5 → 1`; `1 × 49,99 % → 0` = sin anticipo), 1 centavo fijo, anticipo fijo acotado al total, total negativo/0/desbordamiento, política desactivada o inexistente = sin anticipo (sin exigir cuenta), clínica sin cuenta o con cuenta inactiva = error, cuenta de otra clínica no se usa, límite CoDi (igual al límite pasa; +1 centavo = `EXCEEDS_CODI_LIMIT`), `qr_ttl` igual al máximo pasa, `qr_ttl` mayor falla al configurar (no se guarda) y al cotizar.

## 3. Lo que NO se pudo ejecutar

- **Todo lo que requiere PostgreSQL** (no hay PostgreSQL, Docker, Flyway ni Testcontainers): `tools/migrations/payments_m_unknown_schema_test.sh`, `tools/migrations/payments_m1_schema_test.sh` (solo `bash -n` y `check_migrations.py`) y `DepositPolicyAndAccountIT` (se salta sin `PAYMENTS_IT_JDBC_URL`; además surefire no ejecuta los `*IT`). El SQL de las dos migraciones **no se ha ejecutado nunca**: hay que correr los dos scripts y el IT en un entorno con PostgreSQL antes de integrar. No se declara PASS de nada de eso.
- `PaymentsIsolationArchTest` y cualquier prueba de `clinerya-app`: `clinerya-app` no compila offline (falta `spring-boot-starter-websocket` en `~/.m2`). Mis clases no usan `PeyApiKey` ni tocan otros módulos.

## 4. Contratos para otros agentes

**Estados** (`com.jclinical.payments.domain.intent`): `PaymentIntentStatus { ASSESSING, ISSUING, ISSUED, ISSUE_FAILED, UNKNOWN, RISK_PENDING, PAID, REVIEW_REQUIRED, EXPIRED, CANCELLED, CLOSED }` (nombres = valores de la columna `status`), `isLive()` (todo salvo `ISSUE_FAILED` y `CLOSED`), `fromDatabase(String)`. `PaymentIntentTransitions.isAllowed(from, to)`, `allowedFrom(from)`, `requireAllowed(from, to)` (lanza `IllegalPaymentIntentTransitionException`), `INITIAL_STATUS = ASSESSING`. Sin lógica de servicio; el CAS en base lo hace quien actualiza (I3).

**M-unknown (`payments`)**: `ck_payment_intents_status` con 11 estados; `ux_payment_intents_live_request` (único parcial sobre `appointment_request_id` donde `status NOT IN ('ISSUE_FAILED','CLOSED')`); `payment_intents.source_event_id UUID` (nullable, índice único `ux_payment_intents_source_event`); `payment_intents.patient_hmac_kid VARCHAR(50)` (nullable, formato `[A-Za-z0-9._-]{1,50}`); `payments.consumed_commands(command_id UUID PK, outcome VARCHAR(40) NOT NULL con ^[A-Z][A-Z0-9_]*$, request_id UUID NOT NULL, reason VARCHAR(100), created_at TIMESTAMPTZ default now())`, índice por `request_id`. Quien inserta debe hacerlo `ON CONFLICT (command_id) DO NOTHING` y leer el `outcome` existente en caso de replay.

**M1 (`payments`)**: `clinic_pey_accounts(clinic_id PK, pey_account_ref UNIQUE, cash_bank_account_id UUID NOT NULL, api_key_ref, active, created_at, updated_at, version)`; `deposit_policies(clinic_id PK, enabled DEFAULT FALSE, mode FIXED|PERCENT, fixed_amount_cents, percent_basis_points, qr_ttl_seconds, ...)`.

**Dominio B2**:
- `com.jclinical.payments.domain.account`: `ClinicPeyAccount(clinicId, peyAccountRef, cashBankAccountId, apiKeyRef, active)`, `ClinicPeyAccountPort { Optional<ClinicPeyAccount> findByClinic(UUID); void save(ClinicPeyAccount) }`, `PeyAccountNotConfiguredException` (con `clinicId()`). B10 usa `cashBankAccountId` de esta cuenta.
- `com.jclinical.payments.domain.policy`: `DepositPolicy` (`fixed(...)`, `percent(...)`), `DepositMode`, `DepositLimits(maxChargeCents, maxQrTtl)`, `DepositPolicyPort { findByClinic, save }`, `DepositPolicyService(policies, accounts, limits)` con `DepositQuote quoteDeposit(UUID clinicId, long serviceTotalCents)` y `void configure(DepositPolicy)`, `DepositQuote(decision {NOT_REQUIRED, REQUIRED, EXCEEDS_CODI_LIMIT}, amountCents, qrTtl)`, `QrTtlOutOfRangeException`.
- Infra: `JdbcClinicPeyAccountRepository`, `JdbcDepositPolicyRepository`, `DepositPolicyConfig`. Propiedades nuevas (sin valor por defecto; sin ellas `DepositPolicyService` no se crea): `app.payments.codi.max-charge-cents` y `app.payments.pey.max-qr-ttl-seconds`. No se tocó `application.yml`: quien despliegue o A3/B6 debe definirlas (los valores reales dependen de Q-L3/Q-L4).

## 5. Archivos fuera de alcance tocados

Ninguno de otros módulos. Compartidos: `docs/migraciones-payments.md` (se añadieron al final las secciones M-unknown y M1; si B5/B3 u otro agente edita el mismo archivo habrá que resolver el conflicto de fusión, conservando todas las secciones). No se tocaron `pom.xml`, `application.yml` ni los paquetes `webhook`/`secret`.

## 6. Discrepancias y decisiones para el orquestador

1. **Fila «cualquier estado vivo → REVIEW_REQUIRED» (§4):** se implementó literal: desde `ASSESSING`, `ISSUING`, `ISSUED`, `UNKNOWN`, `RISK_PENDING`, `PAID`, `EXPIRED` y `CANCELLED` (todo vivo distinto de `REVIEW_REQUIRED`). Incluye `PAID → REVIEW_REQUIRED` (necesario para SLOT_LOST tras `confirmed`) pero choca en espíritu con «un segundo pago no cambia el estado» y permite `ASSESSING/ISSUING → REVIEW_REQUIRED`, donde aún no puede haber pago. Si se prefiere más estricto, basta quitar esos estados del bucle de `PaymentIntentTransitions.build()` y de la tabla `EXPECTED` de la prueba.
2. **Fila «ASSESSING / ISSUING → ISSUE_FAILED / UNKNOWN» (B12):** se tomó como `ASSESSING → ISSUE_FAILED` e `ISSUING → UNKNOWN` (más `ISSUING → ISSUE_FAILED` por otra fila); **no** se permite `ASSESSING → UNKNOWN` (aún no se llamó a Pey).
3. **Forma de la política de anticipo:** el plan solo dice «política de anticipo» y «monto en centavos desde la política»; se modeló como `FIXED` (centavos) o `PERCENT` (puntos base del total del servicio, que lo aporta el catálogo, nunca el LLM). Con `FIXED` el anticipo se acota al total del servicio. Si el Líder quería otra forma (p. ej. solo monto fijo por servicio), es un cambio local.
4. **Llave de Pey por clínica:** B2 no guarda la llave; solo `api_key_ref` (referencia). El cifrado en base que menciona el `package-info` de infra queda para B3/PeyClient (decisión pendiente).
5. **Límites configurables sin valor por defecto** (Q-L3: 6 000 UDIs con vigencia no verificada; Q-L4 vigencia máxima de Pey desconocida hasta el B3-spike): fail-closed.
6. **`patient_hmac_kid` nullable y sin valor por defecto** (las filas de M2 no registraron versión; no se inventa `v1`). `consumed_commands.outcome` solo se restringe por formato (códigos en mayúsculas), porque el plan no enumera todos los resultados (`REJECTED_EXPIRED` es el único nombrado); si se quiere enumerar, es una migración posterior.
7. La migración M-unknown incluye una precondición (aborta con mensaje claro si una solicitud ya tiene más de un intent vivo) antes de crear el índice único.
