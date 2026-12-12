# Informe de ejecución · rama `CLINYA-75-b14-b11-casos` (Claude W2-C2: B14 + M-casos + B11)

Plan CLINYA-2 v4.19, ola 2. Autorizado por Julio Cuellar (instrucción directa en sesión).

## 1. Tareas completadas y commits

| Parte | Commit | Contenido |
|---|---|---|
| B14 + M-casos (CLINYA-75) | `8309a99` | `V20261212_1400__payments_m_casos.sql`; `tools/migrations/payments_m_casos_schema_test.sh` y `payments_m_casos_check.sql`; dominio `ledger`, `conflict`, `agenda`, `refund`, `tx`, parte de `review` e `intent`; adaptadores JDBC y `PaymentCasesConfig`; sección M-casos en `docs/migraciones-payments.md` |
| B11 (CLINYA-77) | el commit que incluye este archivo (`git log -1 -- docs/planes/ejecucion/CLINYA-75-b14-b11-casos.md`) | `ReviewCaseService`, puertos de outbox y notificación, extensión de `ReviewCasePort`/`PaymentIntentPort`, adaptadores JDBC, cableado y este informe |

No se implementó B6, B8, B9 ni B12.

## 2. Pruebas

Comando: `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-payments/clinerya-payments-domain,clinerya-payments/clinerya-payments-infra -am` (sin `-am` no resuelve `clinerya-core`).

- Resultado final: `clinerya-payments-domain` 226 pruebas, 0 fallos (más 38 de core vía `-am`); `clinerya-payments-infra` 74 pruebas, 0 fallos; BUILD SUCCESS.
  - B14: 177 pruebas de dominio nuevas o ajustadas (clasificador por tabla, servicio de conflictos, reproceso con permutaciones, reembolsos, transiciones), 65 de infra.
  - B11: +49 de dominio (`ReviewCaseServiceTest` 48, 1 de notificación en `HardConflictServiceTest`), +9 de infra (adaptadores y cableado).
- ROJO B14 (compilación; faltaban los paquetes): `package com.jclinical.payments.domain.agenda does not exist`, `cannot find symbol` de `HardConflictService`, `PaymentLedgerPort`, etc.
- ROJO B11 (compilación): `ReviewCaseServiceTest.java:[45,13] cannot find symbol` (`ReviewCaseService`), `RecordingOutbox`/`RecordingNotifications` sin `PaymentOutboxPort`, `ConfirmedPayment`, `CaseNotificationPort`; en infra `PaymentCasesConfigTest` sin `noopCaseNotificationPort()` ni `unavailablePaymentOutbox()`.
- VERDE: las mismas pruebas tras implementar (salida arriba). Los fallos intermedios fueron del propio test (falta de import, un `assert` del rollback, `ArgumentCaptor` con varargs).
- Honestidad TDD: en los adaptadores JDBC de B14 el ROJO no se capturó por separado (adaptador y prueba se corrieron juntos la primera vez). Los de B11 sí tienen ROJO solo en el cableado; las pruebas de SQL de `JdbcReviewCases`/`JdbcPaymentIntents` de B11 se escribieron después del adaptador.
- Cobertura (jacoco del padre, instrucciones; clases nuevas de dominio): 94,7 %, ninguna clase con lógica bajo 83 % (`ReviewCaseService` 90 %, `HardConflictService` 92 %, `PaymentClassifier` 97 %, `RefundService` 97 %, `LedgerReprocessService` ramas 16/18). Infra (persistence + config): 78 % agregado; `JdbcPaymentRefunds` 73 % y `PaymentCasesConfig` 44 % (métodos `@Bean` de ensamblado sin contexto Spring) quedan bajo el 80 %. No se midió cobertura de los scripts SQL.
- ArchUnit: `mvn -o test -pl clinerya-app -am -Dtest='*ArchTest' -Dsurefire.failIfNoSpecifiedTests=false` → 10 pruebas, 0 fallos, BUILD SUCCESS (`PaymentsIsolationArchTest` 4 OK; esta vez `clinerya-app` sí compiló offline).
- Migraciones: `python3 tools/migrations/check_migrations.py --base-ref CLINYA-2-impl` → «Migraciones OK (87 archivos, 1 nuevos)»; validador: 14 pruebas OK.

## 3. Lo que NO se pudo ejecutar ni verificar

- **Todo lo que requiere PostgreSQL** (no hay PostgreSQL, Docker, Flyway ni Testcontainers): `tools/migrations/payments_m_casos_schema_test.sh` (solo `bash -n`), `tools/migrations/payments_m_casos_check.sql` y `PaymentCasesIT` (se salta sin `PAYMENTS_IT_JDBC_URL`; surefire no corre `*IT`). **El SQL de la migración y todo el SQL de los adaptadores (incluido el `UPDATE … FROM … LEFT JOIN` del override D5) no se ha ejecutado nunca**; solo se verificó su texto con `JdbcTemplate` simulado. Correr el script y el IT antes de integrar.
- El backfill desde `payment_intents` y el reproceso de la bandeja M3 solo están probados con dobles en memoria.
- Los paths de la bandeja `/data/paidAt`, `/data/currency` y el tipo de evento `payment.completed` son **provisionales** (no hay documentación de Pey en el repo).
- No hay adaptador real de `HoldReadPort` hacia Agenda (D-4): por defecto responde `UNKNOWN` y un pago tardío se clasifica `LATE`, nunca `SLOT_LOST` adivinado.

## 4. Contratos para otros agentes

Tablas nuevas (esquema `payments`): `payment_transactions` (PK `transaction_id`; `intent_id`, `clinic_id`, `charge_id`, `amount_cents BIGINT`, `currency`, `paid_at`, `transaction_class` PRIMARY/DUPLICATE/LATE, `source` WEBHOOK/BACKFILL_INTENT/REPROCESS_INBOX; única `PRIMARY` por intent), `payment_review_cases` (únicos `(transaction_id, case_type)` y `(intent_id, case_type)` sin transacción; `status` OPEN/RESOLVED; `accounting_disposition`; CHECK de resolución), `payment_review_case_log`, `payment_refunds` (llave idempotente única), `payment_refund_history`.

Dominio (`com.jclinical.payments.domain`):
- `conflict.HardConflictService#record(PaymentObservation)` → `ConflictResult(outcome, transactionClass, caseType, caseId, movedToReview, eligibleForRiskAssessment)`. **B8** debe llamarlo desde el webhook procesado y, si `eligibleForRiskAssessment`, hacer él `ISSUED/EXPIRED → RISK_PENDING` y el outbox. Excepciones: `IntentNotFoundException`, `PaymentObservationMismatchException`, `PaymentNotApplicableException` (ASSESSING/ISSUING: el webhook queda RECEIVED), `LedgerImmutableFieldMismatchException`, `ConcurrentIntentChangeException`.
- `review.ReviewCaseService`: `openMissingFormalCases(limit)`, `onBookingFailed(BookingFailure(intentId, holdId, reason))` (**B9** lo invoca al recibir `appointment.booking.failed`; `reason = "SLOT_LOST"` pasa `PAID→REVIEW_REQUIRED`, otro motivo solo abre `BOOKING_FAILED`), `findCase`, `listOpen`, `logOf`, `setDisposition`, `resolve`, `overrideToPaid(clinicId, caseId, CaseActor, note)`, `closeUnpaid(clinicId, caseId, CaseActor, note, evidence, qrNoLongerCollectible)`. `CaseActor(staffId, administrator)` lo arma la capa web desde el token (**B12** o el controlador de casos); el servicio filtra por `clinicId`.
- Puertos que otros implementan: `review.PaymentOutboxPort#enqueueConfirmed(ConfirmedPayment)` (**B8**; `ConfirmedPayment(intentId, clinicId, requestId, holdId, attemptNumber, amountCents, currency, paidAt, transactionId, overridden)`, sin PII; se invoca dentro de la transacción del override) y `review.CaseNotificationPort#caseOpened(clinicId, caseId, type)` (**B12**; dentro de la transacción, una vez por caso nuevo, nunca en replay). Por defecto en `PaymentCasesConfig`: el outbox lanza `IllegalStateException` (el override falla y revierte en vez de perder el evento) y la notificación es no-op; ambos con `@ConditionalOnMissingBean`.
- `agenda.HoldReadPort#find(UUID holdId)` → `HoldView(holdId, status, expiresAt)`: Agenda/integración debe aportar el bean; hasta entonces, `UNKNOWN`.
- `intent.PaymentIntentTransitions#requireReviewAllowed(from, ReviewTrigger)` es la guarda para cualquier paso a `REVIEW_REQUIRED` (B8/B12 deben usarla): `DUPLICATE_PAYMENT` nunca; desde `PAID` solo `SLOT_LOST`.
- Reproceso: `ledger.LedgerReprocessService#reprocess(maxRows)` y, si `app.payments.ledger.reprocess-on-startup=true`, `LedgerReprocessRunner`. Tipos de evento liquidado: `app.payments.pey.settled-event-types` (por defecto `payment.completed`).
- Reembolsos: `refund.RefundService` (register, markCompleted, markFailed, reconcile, findOverRefunded; solo administrador; tope acumulado con `SELECT … FOR UPDATE` sobre el ledger).

## 5. Archivos fuera de alcance tocados

Ninguno fuera de `clinerya-payments`, la migración nueva, `tools/migrations/payments_m_casos_*`, `docs/migraciones-payments.md` (sección propia) y este informe. Se modificaron los archivos de ola 1 `PaymentIntentTransitions`, `IllegalPaymentIntentTransitionException` y `PaymentIntentTransitionsTest` (decisión 1 de §6).

## 6. Discrepancias y dudas para el orquestador

1. **Plan §4, fila «cualquier estado vivo → REVIEW_REQUIRED (SLOT_LOST, AMOUNT_MISMATCH, DUPLICATE)» frente al último párrafo de §4, E2 y el encargo («el segundo pago no cambia el estado»).** Se siguió el encargo: un segundo pago solo va al ledger y abre caso `DUPLICATE`. `PAID → REVIEW_REQUIRED` queda solo para `SLOT_LOST`; se añadió `ReviewTrigger` y `requireReviewAllowed`. Además `ASSESSING` e `ISSUING` ya no pasan a `REVIEW_REQUIRED` (no hay cobro pagable; un webhook ahí queda RECEIVED, F-04). Esto endurece la tabla de ola 1.
2. **Unicidad de casos:** el plan dice única por transacción; se implementó por `(transaction_id, case_type)` para que una transacción primaria pueda tener un caso `FRAUD_*` resuelto y luego `SLOT_LOST`. Un replay nunca reabre un caso resuelto.
3. **Ledger sin trigger:** el repositorio no usa triggers; el «nunca se actualiza» se garantiza porque el puerto no tiene UPDATE/DELETE y una prueba lo verifica. Si el Líder quiere defensa en la base, falta un trigger `BEFORE UPDATE OR DELETE` en otra migración.
4. Pagos `AMOUNT_MISMATCH` se registran como `PRIMARY` (el dinero entró) y mueven el intent a revisión; el override D5 con ese caso es posible (precondición O-Q cumplida). Si el Líder prefiere otra clase, es un cambio local en `PaymentClassifier`.
5. Intent con columnas de cobro pero sin id de transacción: cualquier transacción nueva se clasifica `DUPLICATE` (conservador).
6. `closeUnpaid` (REVIEW_REQUIRED → CLOSED sin pago) se añadió porque el plan lo permite en §4 y sin él los casos sin dinero no tienen salida; exige evidencia y que no haya pago primario.
7. Override D5 con caso con dinero fija la disposición `TICKET_AND_ENTRY` si no la tenía; con otra disposición ya fijada se rechaza (`DISPOSITION_CONFLICT`).
8. Las notas de casos son texto libre de un administrador: se limitan a 1000 caracteres pero no se pueden filtrar PII automáticamente; la UI debe avisar.
