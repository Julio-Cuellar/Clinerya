# CLINYA-3 DP2 — Pagos digitales, Fase 2: reenviar el QR vigente al paciente. Contratos vinculantes de los 4 frentes

Plan aprobado por Julio Cuellar: `docs/planes/plan-pagos-digitales.md` (§5 Fase 2 = tareas 2.1–2.5, §6 casos 2 y 3, §3 arquitectura).
La Fase 1 (solo lectura con evidencia) ya está fusionada: `docs/planes/ejecucion/CLINYA-3-DP-contratos.md` sigue vigente y sus
decisiones (1–7) aplican igual. **Esta fase añade SOLO la acción «Reenviar el QR vigente».** NO se implementan reemisión, resolución de casos ni
el caso UNKNOWN (fases 3 y 4); sus `allowedActions` siguen `enabled=false`, `reason="NOT_AVAILABLE_YET"`.

## 1. Qué hace la acción
Un usuario con `MANAGE_ACCOUNTING` ve un intent `ISSUED` con QR vigente (vence en más de 2 min) y sin pago, confirma el importe y pulsa «Reenviar QR».
Payments registra una acción `REQUESTED` y publica `payment.codi.resend.requested` (en la misma transacción, vía el publicador de eventos existente).
Automation vuelve a mandar al paciente **el mismo QR** (mensaje tipo `QR_RESEND`); responde con `payment.staff_action.processed` y Payments cierra la
acción (`COMPLETED`/`REJECTED`). **Jamás** se crea un cargo ni se llama a Pey. El texto del QR nunca viaja en el evento ni se muestra.

## 2. Contratos Java creados en este esqueleto (NO los cambies; si uno es defectuoso impleméntalo tal cual y repórtalo)
- `clinerya-core/.../events`: `PaymentQrResendRequestedEvent`, `PaymentStaffActionProcessedEvent` (constantes de `outcome`), claves
  `DomainEventRoutingKeys.PAYMENT_CODI_RESEND_REQUESTED` / `PAYMENT_STAFF_ACTION_PROCESSED`, registradas en `NewEventRoutingKeys` y su inventario.
- Colas YA declaradas: `AutomationRabbitConfig.PAYMENT_RESEND_REQUESTED_QUEUE` (= `automation.payment.codi.resend.requested`) y
  `PaymentsRabbitConfig.STAFF_ACTION_PROCESSED_QUEUE` (= `payments.staff_action.processed`). El listener de cada cola lo agrega su dueño (D / B).
- `clinerya-payments-domain/.../digital`: `PaymentStaffAction` (record + enums `Kind`, `Status`), `PaymentStaffActionStore` (puerto; implementa A),
  `ResendFactsPort` + `ResendFacts` (puerto; implementa A, lectura con `SELECT ... FOR UPDATE`).
- Ya existentes que usarás: `com.jclinical.payments.domain.tx.Atomic`, `DomainEventPublisherPort`, `DigitalPaymentsPermissionPort` (`canManage`).

## 3. API REST (la implementa B; la consume C)
Base `/api/v1/clinics/{clinicId}/payments/digital`. Todo recibe `Principal` y exige `MANAGE_ACCOUNTING` (403 sin permiso; 404 si el intent/acción no existe o es de otra clínica).
- `POST /{intentId}/actions/resend-qr` — encabezado **obligatorio** `Idempotency-Key` (1–64 caracteres `[A-Za-z0-9_-]`; ausente o inválido → 400).
  Cuerpo `{ "confirmedAmountCents": 12550, "note": "opcional, ≤ 500" }`.
  - `202` `{ "actionId":"…", "status":"REQUESTED" }`. Reintento con la misma llave y mismo cuerpo → `202` con la **misma** acción y **sin** evento nuevo.
  - `400` `{ "reason":"AMOUNT_MISMATCH" }` si `confirmedAmountCents` ≠ importe del intent; `400` si falta/ inválida la llave.
  - `409` `{ "reason": <código> }` con códigos: `INTENT_NOT_ISSUED`, `QR_EXPIRING` (vence en ≤ 2 min o ya venció), `ALREADY_PAID`, `IDEMPOTENCY_KEY_REUSED` (misma llave, cuerpo distinto).
  - `429` `{ "reason":"RESEND_RATE_LIMITED" }` + `Retry-After` (s): máximo 3 reenvíos por intent por hora y al menos 2 min entre ellos.
- `GET /{intentId}/actions/{actionId}` → `{ "actionId","kind","status","outcomeCode"|null,"createdAt","updatedAt" }` (para el sondeo del frontend).
- `GET /{intentId}` (detalle, ya existe): `allowedActions` ahora trae `RESEND_QR` con `enabled=true` si el intent está `ISSUED`, vence en más de 2 min y el
  usuario puede gestionar; si no, `enabled=false` y `reason` = `QR_EXPIRING` | `INTENT_NOT_ISSUED` | `NO_PERMISSION` | `RESEND_RATE_LIMITED`. Las demás acciones siguen `NOT_AVAILABLE_YET`.
  La línea de tiempo incluye entradas `source="ACTION"` (acción pedida / completada / rechazada, con `code` = tipo o `outcomeCode`).
Reglas del servicio (B, dentro de `Atomic`): bloquea con `ResendFactsPort.lockAndRead`, reevalúa la política con el intent bloqueado, busca la llave
(`findByIdempotencyKey`), cuenta límites, `insertRequested`, publica el evento con `eventId` **determinista** por acción (`UUID.nameUUIDFromBytes("resend:"+actionId)`).
Un `Clock` inyectable en UTC para todas las comparaciones.

## 4. Reparto de archivos (dueño único) — Fase 2
Abreviaturas: `pay-dom` = `clinerya-payments/clinerya-payments-domain/src/main/java/com/jclinical/payments/domain`; `pay-inf` = `clinerya-payments/clinerya-payments-infra/src/main/java/com/jclinical/payments/infra`; `aut-dom`/`aut-inf` análogo en `clinerya-automation`; `fe` = `clinerya-frontend/src`.

**A — Persistencia** (prefijo de BD `dp2a_`)
- Migración `clinerya-app/src/main/resources/db/migration/V20261216_0910__payments_staff_actions.sql`: tabla `payments.payment_staff_actions` con las columnas del record
  `PaymentStaffAction` (+ `CHECK` en `kind`/`status`; `note` ≤ 500; sin PII; comentarios en español; aditiva; NO tocar `expires_at`). Índices: `UNIQUE (clinic_id, idempotency_key)`;
  `UNIQUE (intent_id) WHERE status='REQUESTED' AND kind IN ('REISSUE_QR','REISSUE_AFTER_UNKNOWN')`; `(clinic_id, kind, created_at)`; `(intent_id, kind, created_at)`.
- `pay-inf/adapters/out/persistence/JdbcPaymentStaffActions.java` (implementa `PaymentStaffActionStore`; `insertRequested` resuelve la carrera de la llave con `INSERT … ON CONFLICT (clinic_id, idempotency_key) DO NOTHING`
  y relee) y `JdbcResendFacts.java` (implementa `ResendFactsPort`: `payment_intents … FOR UPDATE`; `qrExpiresAt` = el vencimiento del QR del intent/trabajo de emisión; `hasPayment` = transacción, recibo o webhook vinculado).
- `pay-inf/config/DigitalPaymentsPersistenceConfig.java`: añade los dos beans. `JdbcDigitalPaymentsReader`: añade a la línea de tiempo las entradas `ACTION` desde `payment_staff_actions`.
- `tools/migrations/payments_staff_actions_schema_test.sh` y todas sus pruebas (IT con BD real: unicidad de llave, `markProcessed` idempotente y por clínica, conteos, `lockAndRead` de otra clínica → vacío, bloqueo real).
- Prohibido: servicios, controladores, listeners, `clinerya-automation/**`, frontend.

**B — API y servicio** (sin BD; dobles en memoria de los puertos; prefijo `dp2b_` solo si algo lo necesita)
- `pay-dom/digital/DigitalPaymentActionPolicy.java` (pura: decide `RESEND_QR` según §6 del plan casos 2/3, ventana de 2 min, límites 3/h por intent y 2 min entre reenvíos) y `DigitalPaymentActionsService.java`
  (`requestResend`, `actionStatus`), más excepciones de dominio con `reason`. `DigitalPaymentsQueryService`/`PaymentFailureCauses` (existentes): calcular `allowedActions` con la política y mezclar nada más.
- `pay-inf/adapters/in/web/DigitalPaymentsController.java` (endpoints de §3; mapea excepciones a 400/403/404/409/429), `pay-inf/adapters/in/messaging/StaffActionProcessedListener.java`
  (`@RabbitListener` en `PaymentsRabbitConfig.STAFF_ACTION_PROCESSED_QUEUE`, `ACTION_PROCESSED` → `markProcessed(COMPLETED si outcome=ENQUEUED, si no REJECTED, outcomeCode = outcome)`; imita `RequestResolvedListener`),
  `pay-inf/config/DigitalPaymentsConfig.java` y `DigitalPaymentsProperties` (límites configurables `app.payments.digital.resend-*`).
- Pruebas: política (tabla de casos), servicio (doble envío con la misma llave → un solo evento; QR a 90 s → `QR_EXPIRING`; monto distinto; cuarto reenvío → 429; estado cambiado entre lectura y bloqueo → rechaza; llave con otro cuerpo → `IDEMPOTENCY_KEY_REUSED`), controlador (MockMvc standalone), listener, `PermissionEnforcementArchTest`.
- Prohibido: JDBC, migraciones, `HttpPeyClient`, frontend, `clinerya-automation/**`.

**C — Frontend** (sin BD, sin Java)
- `fe/modules/accounting/digital-payments/` : `PaymentActionDialog.tsx` (muestra el importe en grande y exige reescribirlo/confirmarlo; `crypto.randomUUID()` al **abrir** el diálogo, misma llave en reintentos;
  botón deshabilitado mientras la petición está en curso; sondeo de `GET …/actions/{actionId}` cada 5 s durante 1 min; estados: enviando, en cola, enviado, rechazado con el motivo en español),
  integración en `DigitalPaymentDetail.tsx` (botón «Reenviar QR» solo si `allowedActions` trae `RESEND_QR` con `enabled=true`; si `enabled=false` muestra el motivo en español), bloque de `digitalPaymentsApi` en `fe/shared/api/api.ts`
  (`resendQr`, `actionStatus`; el encabezado `Idempotency-Key`), tipos y textos; pruebas. Las demás acciones siguen sin botón. Nunca se renderiza el texto del QR.
- `npx vitest run src/modules/accounting` en verde (con `--testTimeout=30000` si la máquina está cargada), `npx tsc -b` sin errores, cobertura ≥ 80 % del código nuevo. El host no tiene `node`: si no puedes ejecutar, repórtalo; el supervisor corre las pruebas en un contenedor.

**D — Automation** (prefijo `dp2d_`)
- `aut-dom/service/StaffPaymentActionService.java` + puerto de entrada (`HandleStaffPaymentActionsUseCase`) y la implementación del consumo de `payment.codi.resend.requested`:
  inbox por `eventId` (patrón de `PaymentEventService`), `lockSchedule`, la solicitud debe estar `AWAITING_PAYMENT`, el intent adoptado y la fase `ISSUED`, el QR existir y vencer en más de 2 min;
  reutiliza `deliverQr` (o su extracción) con tipo `QR_RESEND` (el `payment_message_kind` ya existe); la ventana de 24 h la resuelve `OutboundDispatcher` (plantilla o FAILED + **una** alerta).
  Publica `payment.staff_action.processed` con `ENQUEUED|REQUEST_NOT_AWAITING|NOT_ADOPTED|QR_NOT_FOUND|QR_EXPIRING` (`eventId` determinista por `actionId`+`outcome`), por el publicador de eventos existente.
- `aut-inf/adapters/in/messaging/StaffPaymentActionListeners.java` (`@RabbitListener` en `AutomationRabbitConfig.PAYMENT_RESEND_REQUESTED_QUEUE`, `containerFactory = "domainEventListenerContainerFactory"`), envoltura transaccional y config como `TransactionalPaymentEvents`.
- Pruebas: servicio (cada outcome; reentrega del mismo `eventId` → una sola entrega; fuera de ventana de 24 h → una alerta), listener, IT con BD real (`AUTOMATION_IT_JDBC_*`): se encola exactamente un mensaje `QR_RESEND`; `AutomationIsolationArchTest`.
  **No cambies los textos existentes** ni el texto «verificando tu pago» (otro ticket). Si necesitas un texto nuevo para el reenvío, usa el mismo del QR original.
- Prohibido: `clinerya-payments/**`, `clinerya-messaging/**`, frontend.

## 5. Orden de fusión
Esqueleto → A → D → B → C → integración (supervisor: IT de punta a punta de reenvío con BD real, ARCH, MIG, `npm run build`).
