# CLINYA-78 · B12 · Jobs de expiración y conciliación (+ métricas) — informe de ejecución

Agente: W3D. Rama: `CLINYA-78-b12-jobs`. Plan CLINYA-2 v4.19: fila B12 de §8, filas de §4 que nombran a B12, R-04b, R-04c, E3, D-7, I12, F-05.

## 1. Tareas y commits

| Tarea | Commit | Contenido |
|---|---|---|
| B12 | `f47c1a8` | Dominio `payments.domain.jobs` (`PaymentJobsService` y puertos), infra `payments.infra.jobs` (almacén JDBC, outbox de eventos, monitores Micrometer/log, scheduler, configuración), migración `V20261213_1130` (solo índices), `application.yml`, scripts de esquema/IT y `docs/migraciones-payments.md`. |
| Informe | segundo commit | este archivo |

### Qué hace cada etapa (todas CAS por fila + evento en la misma TX; `getCharge` siempre fuera de transacción)

| Etapa | Entrada | Salida |
|---|---|---|
| `failOrphanAssessing` | `ASSESSING` con edad `> orphanAfter` | `ISSUE_FAILED(ASSESSING_ORPHANED)` + `payment.codi.failed` (seguro: en `ASSESSING` nunca se llamó a Agenda ni a Pey). Se eligió «`ISSUE_FAILED`» de R-04b y no «reevaluar PRE_QR»: reevaluar exige el `validUntil` del comando, que no se persiste. |
| `markOrphanIssuingUnknown` | `ISSUING` con edad `> orphanAfter` | `UNKNOWN(ISSUING_ORPHANED)` + `suspended`. Jamás se reemite; si B6 termina después, su CAS pierde y persiste el cobro sobre `UNKNOWN` (F-05, ya implementado en B6). |
| `timeoutRiskPending` | `RISK_PENDING` con edad `> timeout-after` (PT15M; la alerta D-7 salta a 5 min) | `REVIEW_REQUIRED(FRAUD_TIMEOUT)` + `suspended`; el caso `FRAUD_TIMEOUT` lo abre B11 (`openMissingFormalCases`). |
| `expireIssued` | `ISSUED` con `now > expires_at + gracia` (120 s, estricto) | Sin fila `RECEIVED`/`FAILED` (por `chargeId` o `intent_ref`) ni `UNPARSEABLE` cuyo cuerpo mencione el cobro o el intent → `getCharge(chargeId, canal)`: `Found` sin pagos → `EXPIRED` + `suspended(INTENT_EXPIRED)`; `Found` con pagos → **no expira**, cada pago entra a la bandeja como fila `RECEIVED` y lo registra B8/B14 por su camino; `Inconclusive`/excepción → no cierra, reintenta; `ConclusiveNotFound` o `ISSUED` sin `chargeId` → `REVIEW_REQUIRED` (anomalía). Se vuelve a mirar la bandeja dentro de la TX del CAS. |
| `closeExpired` | `EXPIRED`/`CANCELLED` con edad `> close-after` (PT5M) y `now > expires_at + gracia` | Misma prueba; sin pagos → `CLOSED` (libera el índice de intent vivo) + `payment.codi.failed` (`PAYMENT_EXPIRED` / `CHARGE_CANCELLED_UNPAID`): Automation (A4 `onFailed`) pasa a `PAYMENT_FAILED`, libera el hold y avisa al paciente. Pago hallado → bandeja (B8: `EXPIRED→RISK_PENDING` si `paidAt ≤ expires_at`, si no caso `LATE`). `Inconclusive` por más de `close-give-up-after` (PT24H) → `REVIEW_REQUIRED(CLOSE_INCONCLUSIVE)`. |
| `reconcileUnknown` | `UNKNOWN` con edad `> unknown.review-after` (PT1H) | Si B6 alcanzó a guardar el `chargeId`, antes `getCharge` (pago → bandeja, B8 lo lleva a `RISK_PENDING` por R-04a). Si no hay pago, `REVIEW_REQUIRED(UNKNOWN_UNRESOLVED)` + `suspended` + caso `RECONCILIATION` (B11) + alerta. Nunca `EXPIRED` ni reemisión; sin `chargeId` no se consulta a Pey (no hay consulta por referencia). |
| `openFormalCases` | — | `ReviewCaseService.openMissingFormalCases(batch)` (B11, F-06; nadie lo programaba). |
| `publishSnapshot` | — | Gauges por estado y antigüedad máxima; alertas `ISSUING_STUCK` (> `orphan-after`), `RISK_PENDING_STUCK` (> 5 min, D-7), `UNKNOWN_STUCK` (> 10 min). |

Idempotencia y varias instancias: lecturas de candidatos sin bloqueo + `UPDATE … WHERE status = :esperado` (solo quien gana el CAS emite); `eventId` deterministas (`failed` = `UUIDv5(intentId,"failed")` igual que B6; `suspended` = `DeterministicIds.suspendedEventId(intentId, motivo)` igual que B8/B9); la fila recuperada en la bandeja tiene `webhook_id = b12-reconcile-<transactionId>` y no se inserta si la transacción ya está en la bandeja.

Configuración (APAGADA por defecto, `app.payments.jobs.*` en `application.yml`): `enabled=false`, `interval-ms` 60000, `initial-delay-ms` 30000, `batch-size` 50, `lookup-batch-size` 20, `orphan-after` PT3M, `expiry-grace` PT120S, `close-after` PT5M, `close-give-up-after` PT24H, `risk-pending.{alert-after PT5M, timeout-after PT15M}`, `unknown.{alert-after PT10M, review-after PT1H}`, `reconcile.event-type-{qr,push}`. Validaciones de arranque: `orphan-after > total-timeout-ms de PeyClient + 10 s (renewHold) + 30 s de margen` y `unknown.review-after ≥ max-qr-ttl-seconds`. Encendida sin clave de Pey el contexto no arranca (no hay `PeyClient`).

Métricas (Micrometer, etiquetas fijas `status`/`metric`, sin ids): `payments.intents{status}`, `payments.intents.oldest.age.seconds{status}`, `payments.jobs{metric}` (`assessing_failed`, `issuing_to_unknown`, `fraud_timeout`, `issued_expired`, `expiry_blocked`, `expiry_deferred`, `payments_recovered`, `closed`, `unknown_to_review`, `sent_to_review`, `cases_created`, `stage_failed`). Alertas: `ALERT name=payment_<issuing|risk_pending|unknown>_stuck count=N oldestAgeSeconds=S` (ERROR, logger `com.jclinical.payments.alerts`), mismo estilo que `clinerya-messaging`.

## 2. Pruebas (comandos y resultados reales)

```
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m
mvn -o test -pl clinerya-payments/clinerya-payments-domain,clinerya-payments/clinerya-payments-infra -am
PATH=/home/julio_jcode/Documentos/Clinerya-wt/_briefs/pgshim:$PATH PGPORT_IT=55432 PGPASSWORD_IT=<clave> bash tools/migrations/payments_b12_jobs_it.sh
PATH=<shim>:$PATH PGPASSWORD_IT=<clave> bash tools/migrations/payments_jobs_status_index_schema_test.sh
mvn -o test -pl clinerya-app -am -Dtest='*ArchTest,DomainEventTopologyTest' -Dsurefire.failIfNoSpecifiedTests=false
python3 tools/migrations/check_migrations.py --base-ref CLINYA-2-impl
```

- Primer comando: BUILD SUCCESS. `payments-domain` 390 pruebas (45 de `PaymentJobsServiceTest`), `payments-infra` 184 pruebas, 0 fallos/errores; core, messaging y agenda-domain en verde.
- IT contra PostgreSQL real (`localhost:55432`, base temporal `b12_it_<pid>` creada y borrada por el script; no se tocó `medicloud`): `JdbcPaymentJobsStoreIT` 11/11 y `PaymentJobsFlowIT` 15/15. Incluyen: fronteras exactas (`updated_at`/`expires_at` iguales al corte no vencen, 1 ms después sí); CAS perdido (el webhook gana mientras `getCharge` está en vuelo: sin evento); `getCharge` `Found` con pago ⇒ no expira, entra a la bandeja y B8 real lo lleva a `RISK_PENDING` con su `fraud.assessment.requested`; **8 instancias** en paralelo sobre un `ISSUED` vencido ⇒ exactamente 1 transición y 1 `suspended`; 6 instancias recuperando el mismo pago ⇒ 1 fila en la bandeja; atomicidad (falla el outbox ⇒ el CAS se revierte y el siguiente ciclo reintenta); `runAll` con huérfanos, FRAUD_TIMEOUT y UNKNOWN ⇒ casos `FRAUD_TIMEOUT` y `RECONCILIATION` creados por B11 y una segunda pasada sin cambios; cierre `EXPIRED→CLOSED` que libera el índice de intent vivo (se inserta el intento siguiente) y `failed` con `intentId`/`attemptNumber`; pago tardío hallado al cerrar ⇒ B8 abre caso `LATE`, nunca confirma; filas `RECEIVED`/`FAILED`/`UNPARSEABLE` que mencionan el cobro o el intent bloquean (y las ajenas no); coincidencia literal (no `LIKE`).
- Esquema de la migración: 11 PASS (base vacía, datos previos intactos, reversión y reaplicación). `check_migrations.py`: «OK (90 archivos, 1 nuevos)». Arquitectura: 15 pruebas, 0 fallos.
- **RED → GREEN.** Dominio: se escribieron `JobsWorld` y `PaymentJobsServiceTest` primero; RED observado = error de compilación por símbolos inexistentes (`JobsSettings`, `PaymentJobsStore`, `PaymentJobEvents`, …), la razón correcta; luego la implementación y GREEN (43 → 45 pruebas al añadir las fronteras). Infra/IT: las pruebas se escribieron antes que el código, pero **no se ejecutó un RED separado** (se implementó y se corrió todo junto); los IT fallaron una vez por datos de siembra de la propia prueba (`PAID` sin columnas de cobro; reloj fijo vs. `now()` de la base) y se corrigieron las pruebas, no el código.
- **Mutaciones de sanidad** (dominio): `>` → `>=` en la ventana de edad y quitar la estrictez de `expires_at + gracia` hacen fallar `everyWindowIsStrictEvenWhenTheStoreReturnsIntentsExactlyOnTheBoundary` (un primer intento de mutación sobrevivía porque el doble del almacén ya filtraba estricto; se añadieron pruebas con el almacén devolviendo de más y se repitió: mutantes muertos).
- **Cobertura (JaCoCo del propio build, líneas/ramas cubiertas):** `PaymentJobsService` 171/177 líneas y 85/96 ramas; `JobsSettings` 25/28; infra `jobs`: `JdbcPaymentJobsStore` 27/27 líneas (viene de los IT; sin la variable `PAYMENTS_IT_JDBC_URL` surefire los salta), `PaymentJobsConfig` 24/24, monitores y eventos 100 % de líneas, `PaymentJobsScheduler` 10/11. Supera el 80 % del código nuevo.

## 3. No ejecutado

- Pey real (todo `PeyClient` es doble), RabbitMQ real (los eventos se verificaron en la tabla del outbox, no en el broker), arranque completo de `clinerya-app` con `app.payments.jobs.enabled=true` (se probó el ensamblado con `ApplicationContextRunner` y dobles).
- Los `*IT` no corren en un `mvn test` normal; se corren con `tools/migrations/payments_b12_jobs_it.sh`.
- No se mide latencia/volumen: `statusStats` hace `GROUP BY status` sobre toda la tabla de intents cada ciclo (aceptable al volumen esperado; si crece, limitar a estados vigilados o cachear).
- «F-01: abrir caso para todo intent `PAID` que en X min no tenga `BOOKED` ni `booking.failed`»: no está en el alcance de mi fila ni se puede resolver sin leer el estado de Automation (regla 1.6); queda sin dueño.

## 4. Contratos para otros

- Nuevos puertos de dominio (`com.jclinical.payments.domain.jobs`): `PaymentJobsStore`, `PaymentJobEvents`, `PaymentJobsMonitor`, `FormalCases`.
- Eventos que produce B12 (sin PII, con `requestId`, `intentId`, `attemptNumber`): `payment.codi.suspended` con motivos `ISSUING_ORPHANED`, `FRAUD_TIMEOUT`, `INTENT_EXPIRED`, `PEY_CHARGE_NOT_FOUND`, `CHARGE_MISSING`, `CLOSE_INCONCLUSIVE`, `UNKNOWN_UNRESOLVED`; `payment.codi.failed` con `ASSESSING_ORPHANED`, `PAYMENT_EXPIRED`, `CHARGE_CANCELLED_UNPAID`. Automation (A4) ya los consume; `failed` es el único que libera el hold.
- `failure_reason` nuevo en `payment_intents` (mismos códigos); `ReviewCaseService.typeForFailureReason` los manda a `FRAUD_TIMEOUT` o `RECONCILIATION` sin cambios.
- Filas sintéticas en `pey_webhook_inbox`: `webhook_id` con prefijo `b12-reconcile-`, `raw_body = {"source":"B12_RECONCILE"}`, `intent_ref` = intent. B8 las procesa como cualquier webhook; en el ledger quedan con `source = WEBHOOK` (B8 fija esa fuente; no se agregó una nueva para no tocar el CHECK de M-casos).
- Propiedades `app.payments.jobs.*` (arriba). Dependencia nueva: `io.micrometer:micrometer-core` en `clinerya-payments-infra` (versión del BOM de Spring Boot; ya estaba en `~/.m2`).
- Migración `V20261213_1130` (índices). Si otra rama toma la misma versión, `check_migrations.py` lo detecta al integrar.

## 5. Archivos fuera de alcance tocados

`clinerya-app/src/main/resources/application.yml` (propiedades nuevas), `clinerya-app/src/main/resources/db/migration/V20261213_1130__…sql`, `docs/migraciones-payments.md` (sección B12), `tools/migrations/` (2 scripts nuevos), `clinerya-payments-infra/pom.xml` (micrometer-core). No se modificó ningún archivo de B6/B8/B9/B11/B14 ni `HttpPeyClient`; solo se usan sus servicios (`ReviewCaseService.openMissingFormalCases`, la bandeja y B8 por tabla).

## 6. Dudas y decisiones para el Líder

1. **`ConclusiveNotFound` en un `ISSUED`/`EXPIRED`**: lo traté como anomalía → `REVIEW_REQUIRED` (`PEY_CHARGE_NOT_FOUND`) en lugar de expirar/cerrar. Un 404 podría ser una llave de Pey equivocada; confirmar con Pey (Q-P1).
2. **Plazos por defecto inventados (configurables):** `risk-pending.timeout-after` PT15M (el plan dice «X min»; la alerta D-7 sí es 5 min), `close-after` PT5M, `close-give-up-after` PT24H, `unknown.review-after` PT1H (≥ vigencia máxima del QR). Un paciente con QR vencido ve «estamos verificando tu pago» hasta el cierre (suspended al expirar, failed al cerrar), siguiendo la tabla de §4.
3. **No hay `requested` nuevo** para un `RISK_PENDING` atascado: se manda directo a revisión manual (override D5 con el pago ya registrado). Si se quiere reintentar el antifraude, hace falta un `eventId` distinto (el de B8 es determinista por transacción) y reconstruir el contexto POST_WEBHOOK.
4. **`ASSESSING` huérfano → `ISSUE_FAILED`** (no reevaluar PRE_QR), por lo dicho arriba; el reintento queda en Automation (A6).
5. **Antigüedad = `updated_at` del intent** (fijado por la base con `now()` en cada CAS). `attachChargeToUnknown` (B6) también lo actualiza, así que reinicia el reloj de un `UNKNOWN` una vez. Un `UNPARSEABLE` «sin resolver» se define como: sigue `UNPARSEABLE` y su cuerpo menciona el `chargeId` o el `intentId`; no existe mecanismo para «resolverlo», así que bloquea la expiración de ese intent hasta intervención manual (alerta por antigüedad vía `payments.intents.oldest.age.seconds`).
6. `CaseNotificationPort` (aviso in-app a administradores) **sigue siendo `NONE`**: no estaba en mi brief y requiere un puerto del módulo de notificaciones; las alertas de B12 son líneas `ALERT …` y métricas (D6 deja Prometheus fuera del MVP).
7. Con `app.payments.jobs.enabled=true` los jobs y el despachador de B8 (`dispatch.enabled`, por defecto true) deben estar activos a la vez para que un pago recuperado avance; si se apaga B8 las filas `b12-reconcile-*` esperan en `RECEIVED` y bloquean la expiración de ese intent (es lo deseado).
