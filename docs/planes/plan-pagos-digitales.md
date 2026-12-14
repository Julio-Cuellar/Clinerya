# Plan: "Pagos digitales" en Contabilidad (bitácora, estados y acciones sin doble cobro)

Estado: **PROPUESTO, pendiente de tu aprobación. No se ha escrito código.**
Generado por el agente planificador de ECC a partir de una lectura del worktree `Clinerya-wt/CLINYA-3-h3-integracion`
(no se leyeron `application-local.yml`, `.env` ni `pey.env`). Las referencias `archivo:línea` son del código real.

---

## 1. Reformulación de requisitos

Dentro de Contabilidad se agrega una pestaña **"Pagos digitales"** para que el personal autorizado de **una** clínica:

1. **Liste** los intentos de cobro CoDi/Pey de su clínica: paginado; filtros por estado, rango de fechas, monto, paciente
   (por id, sin nombre), solicitud/cita y "solo con error".
2. **Vea el detalle** de cada intento como **línea de tiempo**, con el error en lenguaje claro (causa normalizada + código
   HTTP): transiciones de estado, trabajo de emisión, cada llamada a Pey (evidencia durable nueva), recibo tardío, eventos
   `payment.codi.*`, mensajes al paciente y su entrega, webhooks, decisión antifraude, casos de revisión con su bitácora,
   ledger y acciones del personal. **Nunca** se muestra la clave de Pey, el `qr_payload`, el `chargeId` completo ni el
   cuerpo crudo del webhook.
3. **Actúe sin riesgo de doble cobro**: (a) reenviar el QR vigente; (b) pedir un QR nuevo cuando el intento falló de forma
   segura; (c) política explícita para UNKNOWN y REVIEW_REQUIRED sin `chargeId`; (d) resolver el caso de revisión con nota.
   Toda acción lleva permiso, confirmación con monto, clave de idempotencia, auditoría, límite de frecuencia y paso
   **asíncrono** por eventos/outbox. Nada se manda a Pey desde el controlador.
4. **Contadores** por clínica: UNKNOWN, ISSUE_FAILED, REVIEW_REQUIRED, cola de emisión y edad del trabajo más viejo.
5. **El reenvío pasa por Automation**, el único que conoce el teléfono del paciente (el job solo guarda el HMAC). Respeta la
   ventana de 24 h de WhatsApp: con plantilla aprobada se envía; sin ella, el mensaje queda FAILED y se genera una alerta.

**Criterio de éxito:** Pey es producción y su portal no muestra todas las consultas hechas con tu clave, así que cualquier
intento ambiguo debe poder explicarse **solo con datos de Clinerya**. Ninguna acción de la pantalla puede dejar dos QR
cobrables vivos para la misma solicitud.

### Hallazgos verificados en el código que condicionan el diseño

| # | Hallazgo | Evidencia |
|---|---|---|
| H-1 | El paso a UNKNOWN guarda `failure_reason = null`: la causa se pierde. | `IssuanceWorker.java:283-289` |
| H-2 | El código HTTP y el cuerpo de error solo quedan en un log WARN (y `safeBody` no oculta datos personales: un 4xx de PUSH podría devolver `phoneNumber`). | `HttpPeyClient.java:87-106`, `:198-202` |
| H-3 | `HttpPeyClient` no conoce la clínica; el proveedor sí. | `ClinicPeyClientProvider.java:50-62` |
| H-4 | `max_reissues` **no se aplica localmente**: solo se pasa al antifraude. | `IssuanceAcceptanceService.java:88-104`, `CodiIssuanceService.java:142` |
| H-5 | El outbox borra los eventos entregados: no sirve como historial. | `V56__domain_event_outbox.sql:6-8` |
| H-6 | Los avisos suspended/failed se encolan **sin** `payment_intent_id`: no se pueden correlacionar con el intent. | `PaymentEventService.java:442-444` vs `:120-122`, `:179-180` |
| H-7 | `ReviewCaseService.closeUnpaid` pasa el intent a CLOSED pero **no avisa a Automation**: la solicitud se queda en AWAITING_PAYMENT. | `ReviewCaseService.java:269-302` |
| H-8 | Un intent EXPIRED sigue "vivo" (bloquea uno nuevo) hasta que B12 lo cierra con un GET a Pey. | `PaymentJobsService.java:169-254`, `PaymentIntentStatus.java:44-46` |
| H-9 | El job guarda `call_started_at` y `qr_expires_at` (caducidad conservadora calculada **antes** del POST): es la cota que permite saber cuándo un QR fantasma ya no se puede cobrar. | `V20261215_1410...sql:36-38`, `IssuanceWorker.java:149-152` |
| H-10 | `IssuanceJobStore.stats` es global: mostrarlo a una clínica revelaría el volumen de otras. | `IssuanceJobStore.java:86-92` |
| H-11 | Los casos de revisión no tienen API web hoy; el servicio ya existe. | `ReviewCaseService.java`, `PaymentCasesConfig.java:106-112` |
| H-12 | `automation.outbound_messages.created_at/sent_at` son `timestamp` **sin** zona horaria. | `V60:48-49`, `V63:20` |
| Dep. | Defecto de texto en `PaymentEventService.onSuspended` (`:189-200`): el paciente sin QR recibe "Estamos verificando tu pago". Va en otro ticket; este plan solo lo cita. | — |

---

## 2. Patrones a replicar

| Necesidad | Patrón existente |
|---|---|
| Controlador de pagos bajo la ruta de clínica | `clinerya-payments-infra/.../in/web/DepositPolicyController.java:13-23` |
| Permiso propio de payments implementado en app con `StaffPermissionCheckerPort` | `clinerya-app/.../payments/PeySettingsPermissionAdapter.java:12-24`; `PeySettingsUserResolver.java:13-28` |
| Verificación de permiso en el dominio | `OpeningBalanceService.java:63-80` |
| Pertenencia a la clínica (primera barrera) | `clinerya-app/.../security/ClinicAccessInterceptor.java:37-42` |
| Todo controlador `/api/v1/clinics/**` resuelve al usuario | `PermissionEnforcementArchTest.java:35-52` |
| Aislamiento entre módulos | `PaymentsIsolationArchTest.java:26-45,76-85`; `AutomationIsolationArchTest.java:30-35` |
| Puerto entre módulos en `clinerya-core` | `core/payments/PaymentRequestContactPort.java:12-23` + `PaymentRequestContactAdapter.java:18-32` |
| Lectura JDBC filtrada por clínica sin exponer secretos | `JdbcPaymentQrReader.java:24-45` |
| Caso/intent de otra clínica = "no existe" | `ReviewCaseService.java:151-153` |
| Idempotencia con conflicto si cambia el contenido | `RefundService.java:60-66` |
| Cabecera `Idempotency-Key` | `BillingController.java:70-74`; frontend `shared/api/api.ts:369-374` |
| Puerto opcional con alternativa si el módulo no está | `PaymentCasesConfig.java:91-96` |
| Outbox en la misma transacción | `OutboxPaymentEvents.java:17-61` |
| Ids de evento deterministas (UUIDv5) | `PaymentEventIds.java:35-37` |
| Entrega del QR al paciente | `PaymentEventService.java:155-182` |
| Reintento que posee Automation | `PaymentEventService.java:332-362` |
| Ventana de 24 h, plantilla o FAILED con alerta | `OutboundDispatcher.java:130-137,149-151` |
| Paginación en contabilidad | `JournalEntryController.java:42-50` |
| Pestañas y rutas de Contabilidad | `ContabilidadScreen.tsx:107-117, 172-193, 1473` |
| Menú y permisos en el frontend | `Sidebar.tsx:12,27`; `StaffPermissionsScreen.tsx:79-80` |
| Pruebas JDBC con BD real | `JdbcAsyncIssuanceStoresIT.java`, `PaymentCasesIT.java`, `JdbcPaymentJobsStoreIT.java` |
| Pey de mentira con `HttpServer` | `HttpPeyClientTest.java`, `AsyncIssuanceFlowIT.java` |

**No existen y se crean nuevos:** bitácora de transiciones del intent (el repo no usa triggers, ver
`docs/migraciones-payments.md:265`); evidencia por llamada HTTP; limitador de frecuencia durable (solo existe uno en
memoria, `WebhookRateLimiter`); lista paginada con filtros sobre `payment_intents`.

---

## 3. Arquitectura propuesta

- **Backend en el módulo payments, no en accounting.** Los datos son de payments (regla 1.6) y accounting no puede leer el
  esquema `payments`. "Contabilidad" es solo dónde vive la pantalla.
  Ruta base: `/api/v1/clinics/{clinicId}/payments/digital`. Permiso por `DigitalPaymentsPermissionPort` implementado en
  `clinerya-app` con `VIEW_ACCOUNTING` y `MANAGE_ACCOUNTING`.
- **Evidencia durable (escritura):**
  - `payments.pey_call_evidence`: una fila por llamada a Pey, escrita por `HttpPeyClient` vía `PeyCallEvidencePort`, en
    autocommit y fuera de toda transacción. Si la escritura falla se registra y se ignora: **nunca cambia el resultado**.
  - `payments.payment_intent_status_log`: lo llena un trigger `AFTER INSERT OR UPDATE OF status` (pendiente: Decisión 2).
  - `payments.payment_staff_actions`: auditoría de acciones del personal, con idempotencia.
- **Lectura:** `DigitalPaymentsReadPort` (JDBC) arma lista, resumen y detalle. Los mensajes al paciente se leen por el puerto
  nuevo de core `PaymentMessageLogPort`, que implementa Automation.
- **Acciones:** `DigitalPaymentActionService` evalúa la política pura `DigitalPaymentActionPolicy`; en **una** TX con
  `Atomic` registra la acción y publica por outbox `payment.codi.resend.requested` (reenviar) o `payment.reissue.requested`
  (QR nuevo). Automation traduce la reemisión a su `retry`, que publica el `payment.retry.requested` ya existente y entra
  por el pipeline H3 (`AsyncRetryRequestedListener` → `IssuanceAcceptancePort`). Automation responde con
  `payment.staff_action.processed`.
- **Payments nunca reintenta por sí mismo** (contrato de `PaymentRetryRequestedEvent.java:7-9`): el hold es de Automation y
  Agenda, por eso el QR nuevo pasa por Automation.

---

## 4. Archivos a cambiar

Abreviaturas: `pay-dom` = `clinerya-payments/clinerya-payments-domain/src/main/java/com/jclinical/payments/domain`;
`pay-inf` = `.../clinerya-payments-infra/src/main/java/com/jclinical/payments/infra`; `aut-dom`/`aut-inf` equivalentes de
automation; `fe` = `clinerya-frontend/src`.

| Acción | Archivo | Frente |
|---|---|---|
| CREAR | `clinerya-core/.../core/events/PaymentQrResendRequestedEvent.java`, `PaymentReissueRequestedEvent.java`, `PaymentStaffActionProcessedEvent.java` | 0 |
| MODIFICAR | `clinerya-core/.../DomainEventRoutingKeys.java` (`PAYMENT_CODI_RESEND_REQUESTED`, `PAYMENT_REISSUE_REQUESTED`, `PAYMENT_STAFF_ACTION_PROCESSED`) | 0 |
| CREAR | `clinerya-core/.../core/payments/PaymentMessageLogPort.java` + `PaymentMessageLog.java` (sin teléfono ni cuerpo) | 0 |
| CREAR | `pay-dom/digital/`: `DigitalPaymentsReadPort`, `DigitalPaymentRow`, `DigitalPaymentDetail`, `TimelineEntry`, `DigitalPaymentsFilter`, `DigitalPaymentsSummary`, `PaymentStaffActionPort`, `StaffAction`, `DigitalPaymentsPermissionPort`, `ActionVerdict` (firmas vacías) | 0 |
| CREAR | `pay-dom/pey/PeyCallEvidence.java`, `PeyCallEvidencePort.java` (con `NOOP`) | 0 |
| MODIFICAR | `clinerya-app/src/test/.../DomainEventTopologyTest.java` (3 claves nuevas) | 0 |
| CREAR | migración `V20261216_0900__payments_digital_payments_audit.sql` | A |
| CREAR | migración `V20261216_0910__payments_staff_actions.sql` | A |
| CREAR | `pay-inf/pey/PeyErrorRedactor.java` | A |
| MODIFICAR | `pay-inf/pey/HttpPeyClient.java` (evidencia en `createCharge` y `getCharge`; mismo resultado) | A |
| MODIFICAR | `pay-inf/pey/ClinicPeyClientProvider.java`, `PeyClientConfiguration.java` (pasar clínica + `PeyCallEvidencePort`) | A |
| CREAR | `JdbcPeyCallEvidence`, `JdbcDigitalPaymentsReader`, `JdbcPaymentStaffActions`, `DigitalPaymentsPersistenceConfig` | A |
| CREAR | `tools/migrations/payments_digital_payments_schema_test.sh` | A |
| CREAR | `pay-dom/digital/DigitalPaymentsQueryService`, `DigitalPaymentActionPolicy`, `DigitalPaymentActionService`, `PaymentFailureCauses` | B |
| CREAR | `pay-inf/adapters/in/web/DigitalPaymentsController.java` (incluye endpoints de casos) | B |
| CREAR | `StaffActionProcessedListener`, `DigitalPaymentsConfig` (propiedades `app.payments.digital.*`, alternativa `PaymentMessageLogPort.NONE`) | B |
| MODIFICAR | `PaymentsRabbitConfig.java` (cola `payments.staff_action.processed`) | B |
| CREAR | `clinerya-app/.../payments/DigitalPaymentsPermissionAdapter.java` | B |
| MODIFICAR | `pay-dom/review/ReviewCaseService.java` (`closeUnpaid` gana la variante `closeUnpaidForReissue`) | B |
| CREAR | `aut-inf/.../crossmodule/PaymentMessageLogAdapter.java` | D |
| CREAR | `aut-dom/service/StaffPaymentActionService.java` | D |
| MODIFICAR | `aut-dom/service/PaymentEventService.java` (extraer `deliverQr` y `retry`; pasar intentId/attempt en `notify` de failed/suspended) | D |
| MODIFICAR | `PaymentEventListeners`, `AutomationRabbitConfig`, `TransactionalPaymentEvents`, `AutomationConfig`, cola de salida y `PatientNotification` (campo `paymentMessageKind`) | D |
| CREAR | migración `V20261216_0920__automation_payment_message_kind.sql` | D |
| CREAR | `fe/modules/accounting/digital-payments/`: `DigitalPaymentsPanel.tsx`, `DigitalPaymentDetail.tsx`, `PaymentTimeline.tsx`, `PaymentActionDialog.tsx`, `DigitalPaymentsSummaryCards.tsx`, `types.ts`, `logic.ts` + pruebas | C |
| MODIFICAR | `fe/shared/api/api.ts` (bloque `digitalPaymentsApi`), `ContabilidadScreen.tsx` (tab `pagos`, ruta `pagos-digitales`), `fe/app/AppShell.tsx:497-498` (pasar `permissions`) | C |

No se toca: `clinerya-accounting/**`, `CodiIssuanceService`, `IssuanceWorker` (la evidencia se captura en el cliente HTTP),
`IssuanceAcceptanceService`, `messaging/**`.

---

## 5. Fases y tareas (TDD: ROJO → VERDE)

Comandos comunes (las variables `PAYMENTS_IT_JDBC_*` / `AUTOMATION_IT_JDBC_*` las pone el supervisor apuntando a una BD
temporal con `_briefs/mkdb.sh`):

```bash
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m
ARCH: mvn -o test -pl clinerya-app -am -Djacoco.skip=true -Dtest='*ArchTest,DomainEventTopologyTest' -Dsurefire.failIfNoSpecifiedTests=false
MIG:  python3 tools/migrations/check_migrations.py
FE:   cd clinerya-frontend && npx vitest run src/modules/accounting --coverage && npm run build
```

### Fase 0 — Esqueleto de contratos (supervisor, 0.5 d)
- **0.1** Crear eventos, routing keys, puertos y records vacíos (frente 0). ROJO: claves nuevas sin cola ni consumidor en
  `DomainEventTopologyTest`. VERDE: se declaran las colas `automation.payment.codi.resend.requested`,
  `automation.payment.reissue.requested`, `payments.staff_action.processed`. Riesgo bajo.

### Fase 1 — Solo lectura con evidencia (se fusiona sola; valor inmediato, ~5 días)
- **1.1 (A) Migración `V20261216_0900`.**
  - `payments.pey_call_evidence`: `id`, `clinic_id`, `intent_id NULL`, `operation` (CHECK `CREATE_QR|CREATE_PUSH|LOOKUP_QR|LOOKUP_TX`),
    `started_at TIMESTAMPTZ`, `duration_ms`, `http_status NULL`, `outcome` (CHECK `ACCEPTED|REJECTED|UNKNOWN|FOUND|NOT_FOUND|INCONCLUSIVE`),
    `cause_code`, `error_excerpt VARCHAR(300)`, `response_fields VARCHAR(500)`, `exception_type`, `charge_ref_last4`.
    Índices `(intent_id, started_at)` y `(clinic_id, started_at DESC)`.
  - `payments.payment_intent_status_log`: `id BIGINT IDENTITY`, `intent_id`, `clinic_id`, `from_status NULL`, `to_status`,
    `failure_reason`, `changed_at DEFAULT clock_timestamp()`, `backfilled`. Trigger
    `AFTER INSERT OR UPDATE OF status ... WHEN (OLD.status IS DISTINCT FROM NEW.status)`; respaldo idempotente de los intents
    existentes con `backfilled = true`.
  - Índices nuevos en `payment_intents`: `(clinic_id, status, created_at DESC)` y `(clinic_id, patient_id, created_at DESC)`.
  - Todo aditivo. **No** se toca `expires_at`.
  - ROJO: `payments_digital_payments_schema_test.sh` y `JdbcDigitalPaymentsSchemaIT` (un CAS `ISSUING→UNKNOWN` deja una fila;
    un UPDATE sin cambio de estado, ninguna). Riesgo medio: es el primer trigger del repo (Decisión 2).
- **1.2 (A) `PeyErrorRedactor` + evidencia en `HttpPeyClient`.** El redactor pasa a una línea, corta a 300, oculta secuencias de
  8+ dígitos, correos y CLABE, y borra valores de claves JSON `qrString|qr|image|apiKey|authorization|phone*|clabe|token`.
  `cause_code`: `PEY_BAD_REQUEST(400)`, `PEY_RATE_LIMITED(429)`, `PEY_SERVER_ERROR(5xx)`, `PEY_UNAUTHORIZED(401/403)`,
  `PEY_TIMEOUT`, `PEY_IO_ERROR`, `PEY_INTERRUPTED`, `PEY_UNREADABLE_2XX`, `PEY_OTHER_STATUS`.
  ROJO (`HttpPeyClientTest` con `HttpServer` local): 429 → evidencia `UNKNOWN/429/PEY_RATE_LIMITED`; 2xx sin `id` → solo nombres
  de campo; timeout → `PEY_TIMEOUT`; cuerpo con teléfono de 10 dígitos → oculto; ninguna evidencia contiene la API key ni
  `qrString`; si el puerto de evidencia lanza, el resultado sigue siendo `Unknown`. Riesgo medio (ruta de dinero).
- **1.3 (A) `JdbcPeyCallEvidence` + `JdbcDigitalPaymentsReader`.** Lista con filtros (`status IN`, `[from,to)`, monto, paciente,
  solicitud, `onlyErrors`), siempre con `clinic_id = ?`, `size` ≤ 100, orden `created_at DESC, id`. Resumen **por clínica**.
  Detalle: intent, job, recibo (solo fechas, `charge_id` últimos 4, prefijo del hash), status log, evidencia, antifraude,
  webhooks (**sin** `raw_body`), transacciones, casos + bitácora, acciones del personal.
  ROJO (`JdbcDigitalPaymentsReaderIT`): aislamiento entre clínicas, filtros combinados, paginación, ninguna columna devuelta
  contiene `qr_payload`, `raw_body` ni `pey_charge_id` completo.
- **1.4 (B) `DigitalPaymentsQueryService` + `PaymentFailureCauses` + controlador GET + adaptador de permisos.** Endpoints:
  `GET /payments/digital` (filtros + paginación), `GET /payments/digital/summary`, `GET /payments/digital/{intentId}` (con
  `timeline[]` y `allowedActions[]`, en Fase 1 todas deshabilitadas con su motivo). La causa legible sale de `failure_reason` o,
  si es null y hay evidencia, de la última `cause_code` + `http_status` (corrige H-1 en la vista sin tocar el worker).
  ROJO: sin `VIEW_ACCOUNTING` → `ClinicAccessDeniedException`; intent de otra clínica → no encontrado; UNKNOWN con evidencia 429
  → "Pey limitó las solicitudes (HTTP 429)"; 403/404/400 en MockMvc; `PermissionEnforcementArchTest`.
- **1.5 (D) `PaymentMessageLogAdapter` + migración `V20261216_0920`.** Columna aditiva `payment_message_kind`
  (`QR|QR_RESEND|PROGRESS|NOTICE`). `notify()` de failed/suspended/confirm pasa `intentId`/`attempt` (corrige H-6). El adaptador
  **nunca** devuelve `phone`, `body` ni `last_error` crudo (código normalizado: `TEMPLATE_MISSING`, `PROGRESS_EXPIRED`,
  `QR_EXPIRING`, `CHANNEL_ERROR`); fechas `timestamp` convertidas con la zona del `Clock` (H-12).
- **1.6 (C) Frontend de solo lectura.** Tab "Pagos digitales", ruta `/contabilidad/pagos-digitales[/<intentId>]`, filtros, tabla
  paginada, chip "con error", tarjetas de contadores, línea de tiempo con el error legible y el `chargeId` como `••••ab12`.
  Nunca se renderiza un texto de QR (fixture con campo trampa). Cobertura ≥ 80 % en `digital-payments/`.

### Fase 2 — Reenviar el QR vigente (acción a)
- **2.1 (A)** Migración `V20261216_0910` + `JdbcPaymentStaffActions`: tabla `payment_staff_actions` (`kind`, `idempotency_key`,
  `request_hash`, `actor_user_id`, `note`, `confirmed_amount_cents`, `risk_acknowledged`, `status`, `outcome_code`). Índices:
  `UNIQUE (clinic_id, idempotency_key)`; `UNIQUE (intent_id) WHERE status='REQUESTED' AND kind IN ('REISSUE_QR','REISSUE_AFTER_UNKNOWN')`
  (no puede haber dos reemisiones en curso aunque cambie la clave); `(clinic_id, kind, created_at)` para el límite de frecuencia.
- **2.2 (B)** `DigitalPaymentActionPolicy` (pura) + `requestResend`. Reglas: intent `ISSUED`; `expires_at > now + 2 min`; sin
  transacción ni pago; `MANAGE_ACCOUNTING`; monto confirmado igual al del intent; máx. 3 reenvíos por intent por hora y ≥ 2 min
  entre ellos. En una TX con `Atomic`: `lockAndFind`, reevalúa la política, inserta la acción `REQUESTED` y publica
  `PaymentQrResendRequestedEvent` (`eventId` determinista). `POST /payments/digital/{intentId}/actions/resend-qr` con
  `Idempotency-Key` obligatoria: 202 / 409 con `reason` / 429. ROJO: doble envío con la misma clave → un solo evento; QR a 90 s
  de vencer → `QR_EXPIRING`; monto distinto → 400; cuarto reenvío en una hora → 429; estado cambiado entre lectura y bloqueo →
  se reevalúa y rechaza.
- **2.3 (D)** Consumidor de `payment.codi.resend.requested` en `StaffPaymentActionService`: inbox por `eventId`, `lockSchedule`,
  requiere `AWAITING_PAYMENT`, adopción del intent y fase `ISSUED`; reutiliza `deliverQr` con tipo `QR_RESEND`; la ventana de
  24 h la resuelve `OutboundDispatcher` (plantilla o FAILED + **una** alerta). Publica `payment.staff_action.processed` con
  `ENQUEUED|REQUEST_NOT_AWAITING|NOT_ADOPTED|QR_NOT_FOUND|QR_EXPIRING`.
- **2.4 (B)** `StaffActionProcessedListener`: `REQUESTED → COMPLETED/REJECTED`, idempotente; un `actionId` de otra clínica se ignora.
- **2.5 (C)** `PaymentActionDialog` para el reenvío: muestra el monto y exige confirmarlo; `crypto.randomUUID()` al **abrir** el
  diálogo (misma clave en reintentos); botón deshabilitado mientras la petición está en curso; sondeo cada 5 s durante 1 min.

### Fase 3 — QR nuevo tras fallo seguro (b) y resolución de casos (d)
- **3.1 (B)** `requestReissue` (`ISSUE_FAILED`/`CLOSED`): no hay otro intent vivo; `attempt_number < 1 + max_reissues`
  (corrige H-4 **solo para acciones del personal**); sin transacción; monto confirmado; nota ≥ 5; 1 en curso por intent y 10 por
  clínica por hora. Publica `PaymentReissueRequestedEvent` con id determinista. Riesgo **alto** (dinero).
- **3.2 (D)** Consumidor de `payment.reissue.requested`: inbox, correlación `activeIntentId == previousIntentId`; si la solicitud
  está en `PAYMENT_FAILED`, reutiliza `requestRetry` (hold nuevo + CAS + `payment.retry.requested`); horario tomado →
  `SLOT_UNAVAILABLE`. IT `StaffReissueFlowIT`: si `retry.requested` llega con el intent anterior vivo → `retry.rejected`, **0**
  intents nuevos y **0** POST al Pey de mentira.
- **3.3 (B)** Endpoints de casos `POST .../cases/{caseId}/disposition|resolve|close-unpaid`, delegando en `ReviewCaseService`;
  se valida que el caso pertenezca al intent de la ruta; cada operación queda en `payment_staff_actions` con idempotencia.
- **3.4 (C)** Diálogos de reemisión y de casos con advertencias claras (monto, "intento 2 de 3").

### Fase 4 — UNKNOWN / REVIEW_REQUIRED sin `chargeId` (c)
- **4.1 (B)** `requestReissueAfterUnknown` (solo caso 10 de §6), en **una** TX: reevalúa la política con el intent bloqueado;
  `ReviewCaseService.closeUnpaidForReissue` (la evidencia la arma el sistema: sin `chargeId`, caducidad máxima del QR vencida, 0
  recibos, 0 webhooks no vinculados desde `call_started_at`, 0 transacciones); inserta la acción con `risk_acknowledged = true`;
  publica `payment.reissue.requested`. El intent cerrado **no** publica `failed` (no suelta el hold ni avisa fallo; corrige H-7
  solo en este camino). Riesgo **alto**.
- **4.2 (C)** Diálogo de "riesgo de doble cobro": monto en grande, casilla "Entiendo que si el paciente ya pagó un QR no
  registrado habrá que reembolsar", nota obligatoria, botón rojo.
- **4.3 (opcional, B)** "Verificar con Pey ahora" para intents con `chargeId`: pone en cola un trabajo de B12 (solo GET, nunca
  crea cargos, deja evidencia `LOOKUP_*`). Se difiere si complica B12.

### Fase 5 — Integración y cierre (supervisor, 2 d)
IT de punta a punta con BD real: `ISSUE_FAILED` → reemisión → `retry.requested` → `queued` → worker con `HttpServer` →
`issued` → reenvío → mensaje `QR_RESEND`. Se verifica **exactamente 1 POST** por intent y 0 POST en las rutas bloqueadas. ARCH,
MIG, cobertura ≥ 80 % de los paquetes nuevos, `npm run build`.

---

## 6. Política de acciones por caso (requisito c)

| # | Situación del intent | Reenviar QR | QR nuevo | Motivo |
|---|---|---|---|---|
| 1 | QUEUED / ASSESSING / ISSUING | Prohibido | Prohibido | Emisión en curso; ISSUING ya cruzó la barrera, el POST pudo haberse hecho. |
| 2 | ISSUED vigente (> ahora + 2 min), sin pago | **Permitido** | Prohibido | Hay un QR cobrable vivo: uno nuevo permitiría pagar dos veces. |
| 3 | ISSUED a punto de vencer o vencido sin barrer | Prohibido (`QR_EXPIRING`) | Prohibido | Esperar a EXPIRED→CLOSED, que B12 verifica con un GET. |
| 4 | EXPIRED / CANCELLED (aún vivos) | Prohibido | Prohibido (`WAITING_CLOSE_VERIFICATION`) | Sin prueba de que no se pagó (H-8). |
| 5 | ISSUE_FAILED (pre-POST, o 401/403 que prueba que no se creó cargo) | n/a | **Permitido** (confirmación normal) si `attempt < 1+max_reissues` | Fallo seguro probado. |
| 6 | CLOSED (B12 probó con GET que no hubo pago) | n/a | **Permitido** (confirmación normal) | Ídem. |
| 7 | UNKNOWN **con** `chargeId` | Prohibido | **Prohibido** | Se resuelve con `getCharge` o el webhook; nunca se reemite a ciegas. |
| 8 | UNKNOWN **sin** `chargeId`, menos de 1 h | Prohibido | **Prohibido** | Puede llegar un 201 tardío o un webhook con `metadata.intentId`. |
| 9 | REVIEW_REQUIRED sin `chargeId`, **antes** de `qr_expires_at + gracia` | Prohibido | **Prohibido** (`PHANTOM_QR_MAY_BE_PAYABLE`) | Un QR fantasma podría estar vivo. |
| 10 | Igual que 9, **después** de `qr_expires_at + gracia`, sin recibo, sin transacción y sin webhooks no vinculados en la clínica desde `call_started_at` | Prohibido | **Con confirmación de riesgo**: `MANAGE_ACCOUNTING` (+ admin según Decisión 3), monto tecleado, casilla de riesgo y nota | El fantasma ya no se puede cobrar. Riesgo restante: pago hecho antes de vencer con webhook perdido; se cubre con reembolso. |
| 11 | REVIEW_REQUIRED con recibo tardío (conflicto o sin margen) | Prohibido | **Prohibido** | Hay un QR real con estado incierto: solo se resuelve el caso. |
| 12 | RISK_PENDING / PAID / transacción en el ledger | Prohibido | **Prohibido** | Ya hay dinero: solo override, disposición o reembolso. |
| 13 | REVIEW_REQUIRED por antifraude (FRAUD_*) | Prohibido | **Prohibido** | La decisión es del antifraude o del caso. |
| 14 | Cualquiera con `attempt ≥ 1 + max_reissues` | — | **Prohibido** (`MAX_REISSUES_REACHED`) | Tope de reemisiones. |

Resolver casos (d) se permite con caso abierto, con las reglas de `ReviewCaseService`. La política se calcula **en el
servidor** (el frontend solo pinta `allowedActions`) y se reevalúa con el intent bloqueado (`lockAndFind`,
`JdbcPaymentIntents.java:31-32`) dentro de la TX de la acción.

---

## 7. Reparto en frentes paralelos y orden de fusión

| Frente | Rama sugerida (prefijo de BD) | Archivos que posee (dueño único) |
|---|---|---|
| 0 Esqueleto (supervisor) | `CLINYA-3-dp-esqueleto` | eventos, routing keys y puertos de core; records y puertos de `pay-dom/digital` y `pay-dom/pey/PeyCallEvidence*`; `DomainEventTopologyTest` |
| A Persistencia y evidencia | `CLINYA-3-dp-a-persistencia` (`dpa_`) | migraciones `0900` y `0910`; `HttpPeyClient`, `ClinicPeyClientProvider`, `PeyClientConfiguration`, `PeyErrorRedactor`; stores JDBC; script de esquema; sus pruebas |
| B API y acciones | `CLINYA-3-dp-b-api` (`dpb_`) | servicios y políticas de `pay-dom/digital`; `DigitalPaymentsController`; `StaffActionProcessedListener`; `DigitalPaymentsConfig`; cola nueva en `PaymentsRabbitConfig`; método nuevo de `ReviewCaseService`; `DigitalPaymentsPermissionAdapter`; sus pruebas (dobles de A) |
| C Frontend | `CLINYA-3-dp-c-frontend` | `fe/modules/accounting/digital-payments/**`; `digitalPaymentsApi`; `ContabilidadScreen.tsx`; `AppShell.tsx`; sus pruebas |
| D Automation | `CLINYA-3-dp-d-automation` (`dpd_`) | `PaymentMessageLogAdapter`, `StaffPaymentActionService`, extracciones en `PaymentEventService`, listeners, config, cola de salida, `PatientNotification`; migración `0920`; sus pruebas |

Prohibiciones cruzadas: B no toca JDBC ni migraciones; A no toca servicios ni controladores; D no toca
`clinerya-payments/**` ni `messaging/**`; C no toca Java.
**Orden de fusión:** 0 → A → D → B → C → Fase 5.

---

## 8. Dependencias

- Fase 1 necesita la Fase 0; 2.2 necesita 2.1; 3.2 necesita 2.3; 4.1 necesita 3.1 y 3.3.
- Supone H3 fusionado (job con `qr_expires_at` y `call_started_at`, `AsyncRetryRequestedListener` activo con la bandera). Con la
  bandera apagada la reemisión entra por el `RetryRequestedListener` heredado: mismo contrato.
- Externa (otro ticket): el texto de `PaymentEventService.onSuspended`.
- Pendiente H2 conocido: CAS de renovación del hold en `AppointmentRequest`; no bloquea.

## 9. Riesgos

| Riesgo | Prob. | Impacto | Mitigación |
|---|---|---|---|
| Una acción deja dos QR cobrables (doble cobro) | Baja | Crítico | Política en servidor con el intent bloqueado; índice de intent vivo + índice de una reemisión en curso por intent + `eventId` determinista + inbox de Automation + CAS de la solicitud; prueba de 0 POST en todos los casos prohibidos. |
| Fuga de datos personales o secretos en la evidencia | Media | Alto | `PeyErrorRedactor`, tope de 300, pruebas con teléfono/CLABE/`qrString`/API key; nunca `raw_body` ni `qr_payload` en la API. |
| La escritura de evidencia rompe o retrasa la emisión | Baja | Alto | Autocommit tras la respuesta, `try/catch`, "el resultado nunca cambia" probado; también escribe en timeout. |
| El trigger va contra la convención (sin triggers) | Media | Medio | Decisión 2. Alternativa: escribir el log en cada store. |
| La lista es lenta en clínicas grandes | Media | Medio | Índices nuevos, `size` ≤ 100, rango por defecto de 30 días. |
| Fechas `timestamp` sin zona de `outbound_messages` | Media | Bajo | Conversión con el `Clock` de Automation y prueba con zona MX. |
| WhatsApp fuera de ventana sin plantilla | Alta | Medio | FAILED + alerta única; la línea de tiempo muestra `TEMPLATE_MISSING`. |
| Webhook de pago del QR fantasma llega tras la reemisión (caso 10) | Baja | Alto | Se exige ventana sin webhooks no vinculados; si llega, el flujo LATE/DUPLICATE abre un caso y queda el reembolso. |
| Clic doble o reintento de red | Alta | Bajo | `Idempotency-Key` obligatoria; botón deshabilitado. |
| Se cuelan datos de otra clínica | Baja | Alto | `clinic_id` en toda consulta; ITs de aislamiento; resumen solo de la clínica (H-10). |

## 10. Complejidad y estimación

**Alta** (política de dinero y coordinación Payments/Automation); la lectura (Fase 1) es media.

| Fase | Esfuerzo |
|---|---|
| 0 | 0.5 d |
| 1 | A 3 d · B 2 d · C 3 d · D 1.5 d |
| 2 | A 1 d · B 2 d · D 2 d · C 1 d |
| 3 | B 2.5 d · D 2 d · C 1.5 d |
| 4 | B 2 d · C 1 d (4.3 opcional +1.5 d) |
| 5 | 2 d |

**Total ≈ 33 días-persona**; con 4 frentes en paralelo, **2.5 a 3 semanas** de calendario. La Fase 1 sola entrega en unos
5 días la visibilidad del error, que es la necesidad más urgente.

---

## Decisiones para el dueño (con recomendación)

1. **Dónde vive el backend.** Recomendado: módulo **payments** (`/api/v1/clinics/{id}/payments/digital`), mostrado dentro de
   Contabilidad en el frontend. Accounting no puede leer el esquema `payments` sin romper la regla 1.6.
2. **Bitácora de estados con un trigger de PostgreSQL** en `payment_intents`. Recomendado: **sí**, como excepción documentada
   (el estado lo cambian al menos 4 stores y un trigger que solo inserta no se puede saltar). Alternativa: escribir en cada store.
3. **Permisos.** Recomendado: `VIEW_ACCOUNTING` para ver y `MANAGE_ACCOUNTING` para reenviar, reemitir y resolver casos; para el
   caso 10 (riesgo de doble cobro) exigir además rol ADMIN de la clínica. Alternativa: permiso nuevo `MANAGE_DIGITAL_PAYMENTS`
   (más fino, pero toca core, el catálogo de planes y la pantalla de permisos).
4. **Política para UNKNOWN/REVIEW sin `chargeId`.** Recomendado: la tabla de §6 (prohibido antes de `qr_expires_at + gracia`;
   permitido después, solo con confirmación de riesgo, sin recibo, sin transacción y sin webhooks no vinculados). Alternativa
   conservadora: prohibirlo siempre y que el paciente pida una cita nueva.
5. **Datos del paciente en pantalla.** Recomendado: **no** mostrar nombre ni teléfono; solo el id con enlace al expediente si el
   usuario tiene `VIEW_PATIENTS`.
6. **Retención de la evidencia.** Recomendado: **5 años** (alineado con la conservación contable del CFF), con depuración
   posterior por un job. Son filas pequeñas y sin datos personales.
7. **Límites de frecuencia y `max_reissues`.** Recomendado: reenvío 3 por intent por hora con 2 min entre ellos; reemisión 1 en
   curso por intent y 10 por clínica por hora (configurables en `app.payments.digital.*`). Aplicar `max_reissues` localmente en
   las acciones del personal ya, y abrir otro ticket para los reintentos que pide el paciente (H-4).
8. **Qué recibe el paciente en una reemisión hecha por el personal.** Recomendado: solo el flujo normal ("Estamos generando tu
   QR…" y luego el QR nuevo), sin el mensaje de fallo; por eso el cierre de la Fase 4 no publica `failed`.
