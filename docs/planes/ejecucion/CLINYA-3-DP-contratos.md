# CLINYA-3 DP — Pagos digitales (Fase 1: solo lectura con evidencia). Contratos vinculantes de los 4 frentes

Plan aprobado por Julio Cuellar: `docs/planes/plan-pagos-digitales.md` (léelo completo; esta Fase 1 = tareas 1.1–1.6).
Este documento fija los contratos para que los 4 frentes se implementen en paralelo sin pisarse.

## 1. Decisiones del dueño (aplicadas)
1. Backend en el módulo **payments** (`/api/v1/clinics/{clinicId}/payments/digital`); el frontend lo muestra en **Contabilidad**. `clinerya-accounting/**` no se toca.
2. Bitácora de estados con **trigger** de PostgreSQL en `payments.payment_intents` (excepción documentada a «sin triggers»; solo hace INSERT en su propia tabla).
3. Permisos: `VIEW_ACCOUNTING` para ver, `MANAGE_ACCOUNTING` para actuar (acciones = fases posteriores). El caso de riesgo de doble cobro exigirá además rol ADMIN (fase 4).
4. UNKNOWN/REVIEW sin chargeId: política de §6 del plan (fases 3–4; **no** en esta fase).
5. NO se muestra nombre ni teléfono del paciente: solo `patientId`.
6. Retención de la evidencia: 5 años (el job de depuración es fase posterior; documéntalo, no lo implementes).
7. Límites de frecuencia y `max_reissues` local: fases 2–3, no ahora.
8. **Fase 1 NO incluye acciones.** `allowedActions` se devuelve con las acciones conocidas todas `enabled=false` y `reason="NOT_AVAILABLE_YET"`.
   Tampoco se crean `payment_staff_actions`, eventos `payment.codi.resend.requested` / `payment.reissue.requested` ni consumidores de Automation para acciones.

## 2. Contratos Java ya creados en este esqueleto (NO los cambies; si un contrato es defectuoso impleméntalo tal cual y repórtalo)
- `clinerya-core`: `com.jclinical.core.payments.PaymentMessageLog` (record) y `PaymentMessageLogPort` (con `NONE`).
- `clinerya-payments-domain`, paquete `...domain.digital`: `DigitalPaymentsFilter`, `DigitalPaymentRow`, `DigitalPaymentsPage`, `DigitalPaymentsSummary`,
  `TimelineEntry`, `AllowedAction`, `DigitalPaymentDetailData`, `DigitalPaymentDetail`, `DigitalPaymentsReadPort`, `DigitalPaymentsPermissionPort`.
- `clinerya-payments-domain`, paquete `...domain.pey`: `PeyCallEvidence` (con enums `Operation`, `Outcome`) y `PeyCallEvidencePort` (con `NOOP`).

## 3. API REST (la implementa B; la consume C). JSON, instantes ISO-8601 UTC, importes en centavos enteros
Base `/api/v1/clinics/{clinicId}/payments/digital`. Errores: 403 sin permiso, 404 intent inexistente o de otra clínica (nunca 403), 400 filtro inválido
(`size` fuera de 1..100, `from >= to`, monto mínimo > máximo, estado desconocido). Sin `from`/`to` el servidor usa los últimos 30 días.
- `GET ?status=A,B&from=&to=&minAmountCents=&maxAmountCents=&patientId=&requestId=&onlyErrors=true&page=0&size=20`
  → `{ "rows":[{ "intentId","requestId","patientId","status","attemptNumber","amountCents","channel","failureReason","lastCauseCode","lastHttpStatus","jobState","createdAt","updatedAt","expiresAt" }], "total":N, "page":0, "size":20 }`
- `GET /summary` → `{ "byStatus":{"ISSUED":3,...}, "readyJobs":0, "inFlightJobs":0, "oldestReadyAgeSeconds":0, "openCases":0 }`
- `GET /{intentId}` → `{ "row":{...igual que arriba...}, "maskedChargeRef":"••••ab12"|null, "errorSummary":"Pey limitó las solicitudes (HTTP 429)"|null, "messagesAvailable":true,
  "timeline":[{ "at","source","code","severity","title","detail" }], "allowedActions":[{ "kind","enabled","reason" }] }`
  `timeline` ascendente por `at`; `source` ∈ STATUS, JOB, PEY_CALL, RECEIPT, EVENT, MESSAGE, WEBHOOK, FRAUD, CASE, ACTION, LEDGER; `severity` ∈ INFO, WARN, ERROR.
Controlador: recibe `Principal` (regla `PermissionEnforcementArchTest`) y resuelve usuario como `DepositPolicyController` / `PeySettingsController.ActingUserResolver`.

## 4. Reparto de archivos (dueño único) — Fase 1
Abreviaturas: `pay-dom` = `clinerya-payments/clinerya-payments-domain/src/main/java/com/jclinical/payments/domain`; `pay-inf` = `clinerya-payments/clinerya-payments-infra/src/main/java/com/jclinical/payments/infra`; `aut-*` análogo en `clinerya-automation`; `fe` = `clinerya-frontend/src`.

**A — Persistencia y evidencia** (prefijo de BD `dpa_`)
- Migración `clinerya-app/src/main/resources/db/migration/V20261216_0900__payments_digital_payments_audit.sql`: tablas `payments.pey_call_evidence` y `payments.payment_intent_status_log` (+ trigger `AFTER INSERT OR UPDATE OF status`, respaldo idempotente `backfilled=true`), índices nuevos en `payment_intents` `(clinic_id,status,created_at DESC)` y `(clinic_id,patient_id,created_at DESC)`. Columnas exactas en el plan §5 tarea 1.1. Aditiva; NO tocar `expires_at`; comentarios en español; `check_migrations.py` en verde.
- `pay-inf/pey/PeyErrorRedactor.java`; `pay-inf/pey/HttpPeyClient.java` (graba `PeyCallEvidence` en `createCharge` y `getCharge`; el resultado NUNCA cambia, aunque el puerto lance); `pay-inf/pey/ClinicPeyClientProvider.java` y `pay-inf/pey/PeyClientConfiguration.java` (pasan clínica + `PeyCallEvidencePort`).
- `pay-inf/adapters/out/persistence/JdbcPeyCallEvidence.java`, `JdbcDigitalPaymentsReader.java` (implementa `DigitalPaymentsReadPort`), `pay-inf/config/DigitalPaymentsPersistenceConfig.java` (beans `PeyCallEvidencePort` y `DigitalPaymentsReadPort`).
- `tools/migrations/payments_digital_payments_schema_test.sh` y todas las pruebas (`HttpPeyClientTest` solo AÑADIR casos; `PeyErrorRedactorTest`, `ClinicPeyClientProviderTest`, `JdbcDigitalPaymentsSchemaIT`, `JdbcDigitalPaymentsReaderIT`, `JdbcPeyCallEvidenceIT`).
- `timeline` del lector incluye: STATUS (de `payment_intent_status_log`), JOB, PEY_CALL (evidencia), RECEIPT (solo fechas, chargeId últimos 4, prefijo del hash), WEBHOOK (de `pey_webhook_inbox`, SIN `raw_body`), FRAUD, CASE (+bitácora), LEDGER. No incluye MESSAGE (lo aporta B desde el puerto de core).
- Prohibido: servicios, controladores, `ReviewCaseService`, frontend, `clinerya-automation/**`.

**B — API y servicios** (prefijo `dpb_`)
- `pay-dom/digital/DigitalPaymentsQueryService.java` (permiso, delega en `DigitalPaymentsReadPort`, mezcla `PaymentMessageLogPort`, calcula `errorSummary`, `allowedActions` todas deshabilitadas), `pay-dom/digital/PaymentFailureCauses.java` (cause_code → texto legible en español, p. ej. `PEY_RATE_LIMITED` → «Pey limitó las solicitudes (HTTP 429)»; si `failure_reason` es null usa la última evidencia — corrige el hallazgo H-1 en la vista).
- `pay-inf/adapters/in/web/DigitalPaymentsController.java`, `pay-inf/config/DigitalPaymentsConfig.java` (propiedades `app.payments.digital.*`; `PaymentMessageLogPort` por `ObjectProvider` con `NONE`), `clinerya-app/src/main/java/com/jclinical/app/payments/DigitalPaymentsPermissionAdapter.java`.
- Pruebas con dobles en memoria de `DigitalPaymentsReadPort` y `PaymentMessageLogPort` (no dependas del JDBC de A), MockMvc standalone como `DepositPolicyControllerTest`, y `PermissionEnforcementArchTest` en verde.
- NO definas los beans `DigitalPaymentsReadPort` ni `PeyCallEvidencePort` (son de A). Tu config no debe romper el arranque si faltan: documenta cómo se activa.
- Prohibido: JDBC, migraciones, `HttpPeyClient`, frontend, `clinerya-automation/**`, `ReviewCaseService`.

**C — Frontend** (sin BD)
- `fe/modules/accounting/digital-payments/**` (`DigitalPaymentsPanel.tsx`, `DigitalPaymentDetail.tsx`, `PaymentTimeline.tsx`, `DigitalPaymentsSummaryCards.tsx`, `types.ts`, `logic.ts` + pruebas), bloque `digitalPaymentsApi` en `fe/shared/api/api.ts`, `fe/modules/accounting/screens/ContabilidadScreen.tsx` (+ su prueba: tab «Pagos digitales» con ruta `/contabilidad/pagos-digitales[/<intentId>]`), `fe/app/AppShell.tsx` (solo pasar `permissions` a Contabilidad si hace falta). Solo lectura: sin botones de acción.
- Trabaja contra mocks del contrato JSON de §3. Nunca se renderiza un texto de QR. `chargeId` solo como `maskedChargeRef`. Cobertura ≥ 80 % en `digital-payments/`; `npm run build` en verde (offline, `node_modules` existentes).
- Prohibido: cualquier Java o SQL.

**D — Automation** (prefijo `dpd_`)
- `aut-inf/adapters/out/crossmodule/PaymentMessageLogAdapter.java` (implementa `PaymentMessageLogPort` leyendo `automation.outbound_messages WHERE clinic_id=? AND payment_intent_id=?`; NUNCA devuelve teléfono, cuerpo ni `last_error` crudo → `failureCode` normalizado; fechas `timestamp` sin zona → convertir con la zona del `Clock` de Automation).
- Migración `clinerya-app/src/main/resources/db/migration/V20261216_0920__automation_payment_message_kind.sql`: columna aditiva `payment_message_kind VARCHAR(16) NULL` con CHECK `QR|QR_RESEND|PROGRESS|NOTICE` en `automation.outbound_messages`.
- `aut-dom/service/PaymentEventService.java`: `notify()` de failed/suspended/confirm pasa `intentId`/`attempt` y el tipo (`NOTICE`), y los avisos de QR/progreso llevan su tipo (`QR`, `PROGRESS`); más `PatientNotification`/cola de salida/adaptador JDBC y config necesarios. NO cambies los TEXTOS de los mensajes (el defecto del texto «verificando tu pago» es otro ticket).
- Pruebas: `PaymentMessageLogAdapterIT` (BD real), `PaymentEventServiceTest` actualizado, `AutomationIsolationArchTest` en verde.
- Prohibido: `clinerya-payments/**`, `clinerya-messaging/**`, `clinerya-core/**`.

## 5. Verificación común
`python3 tools/migrations/check_migrations.py`; pruebas de tu módulo con `-am`; ITs con BD real temporal; `mvn -o test -pl clinerya-app -am -Djacoco.skip=true -Dtest='*ArchTest,DomainEventTopologyTest' -Dsurefire.failIfNoSpecifiedTests=false`. Cobertura ≥ 80 % del código nuevo.

## 6. Orden de fusión: 0 (este esqueleto) → A → D → B → C → integración (supervisor).
