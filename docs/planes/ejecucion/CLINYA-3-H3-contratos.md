# CLINYA-3 H3 — Contratos de la emisión asíncrona del QR (4 frentes en paralelo)

Documento **vinculante** para los frentes A, B, C y D. Fuente de diseño: `docs/planes/discusion-h3/PLAN-FINAL.md` (acordado por 4 agentes
y aprobado por el dueño). Este documento fija lo que el plan dejaba abierto para que cuatro agentes trabajen **en paralelo sin pisarse**.
El commit «esqueleto» ya contiene los puertos y registros que se citan (compilan y las pruebas de arquitectura pasan); impleméntalos, no los cambies.

## 1. Decisiones fijadas (el plan las proponía; el dueño las aprobó con estos ajustes)
- Timeout total de Pey **PT60S** (conexión 3 s, lectura 55 s, total 60 s), configurables. Cupos iniciales: 4 llamadas globales, 1 por clínica; cola 100 global / 10 por clínica.
- `HttpPeyClient`: **401/403 siguen siendo `Rejected`** (una API key inválida nunca crea cobro); **400 y 429 pasan a `Unknown`** (sin garantía escrita de Pey); 5xx/timeout/incompleto = `Unknown` como hoy.
- **Bandera raíz `app.payments.codi.async-issuance.enabled` (default `false`)**. Apagada = el comportamiento actual, intacto (listeners legacy → `CodiIssuanceService.handle`). Encendida = intake nuevo (aceptar y encolar) + worker. **Nunca** hay fallback automático de async a síncrono.
- Renovación del hold: se usa el `HoldRenewalPort` actual (la renovación se confirma con su `HoldRenewal.Renewed.expiresAt()`); el CAS de H2 sobre `AppointmentRequest` es trabajo posterior y **no** forma parte de esta entrega (registrarlo como pendiente en el informe).
- No se llama a Pey real ni a ninguna API externa jamás. Pey es producción: todo con `HttpServer` local/fakepey.
- Compatibilidad: ningún evento existente cambia de contrato; `payment.codi.queued` es nuevo y aditivo. Mensajes ya encolados se consumen con los handlers actuales.

## 2. Arquitectura en una frase
`request.resolved`/`payment.retry.requested` → **listener nuevo** (frente C) → `IssuanceAcceptancePort.accept` (frente B, una TX corta: reclama comando, crea intent `QUEUED`, inserta trabajo con cupo, publica `payment.codi.queued` por outbox) → ACK →
**worker** (frente B) reclama trabajos con `IssuanceJobStore.claimNext` (frente A), hace preflight/antifraude/renovación sin TX, y **una TX corta** cruza la barrera (`ASSESSING→ISSUING` + `markCallStarted`) antes del único POST → resultado (`ISSUED`/`ISSUE_FAILED`/`UNKNOWN`) + recibo durable.
Automation (frente D) muestra «generando tu QR» al recibir `queued` y entrega el QR con `issued` como hoy.

## 3. Contratos compartidos (ya en el esqueleto — no modificar firmas)
`clinerya-payments-domain/.../issuance/async/`: `IssuanceJob`, `IssuanceJobState`, `LeasedJob`, `InsertJobResult`, `IssuanceJobStore`, `IssuanceReceipt`, `IssuanceReceiptStore`,
`IssuanceAcceptancePort`, `IssuanceCapacityExceededException`, `IssuanceMetricsPort`, `AsyncIssuanceSettings`. En `IssuanceStore`: `findById` y `markIssuedFromUnknown` (default que lanza `UnsupportedOperationException`; el frente A los implementa).
`clinerya-core`: `PaymentCodiQueuedEvent` y `DomainEventRoutingKeys.PAYMENT_CODI_QUEUED = "payment.codi.queued"`. `PaymentIntentStatus.QUEUED` con transiciones `QUEUED→ASSESSING|ISSUE_FAILED` (nunca a `UNKNOWN` ni a `REVIEW_REQUIRED`).
Automation: la cola `automation.payment.codi.queued` ya está declarada (sin listener) en `AutomationRabbitConfig`; `NewEventRoutingKeys` ya incluye la clave.

Reglas semánticas comunes:
- **Barrera:** `LEASED→CALL_STARTED` + `ASSESSING→ISSUING` en **la misma transacción** (`Atomic`), validando token (`owner`+`generation`) y lease vigente. Solo tras el commit se hace **un** POST. Después de la barrera jamás vuelve a `READY` ni se reintenta; cualquier caída posterior = `UNKNOWN`/revisión.
- **Fencing:** todo heartbeat/transición de job presenta `(owner, generation)`. Recuperar un lease vencido (`recoverExpiredLeases`) incrementa la generación y solo aplica **antes** de la barrera.
- **Recibo tardío (201):** `IssuanceReceiptStore.save` **antes** de decidir estado. Expiración conservadora = `call_started_at + expirationSeconds` (nunca desde la recepción). Si el intent sigue `ISSUING` → `markIssued` normal. Si B12 ya lo puso en `UNKNOWN` y el hold/QR siguen vigentes con margen (`minDeliveryMargin`) y no hay pago/revisión → `markIssuedFromUnknown` + evento `issued` por outbox en la misma TX. Si no → conservar recibo, `NEEDS_REVIEW`, caso de conciliación, **no** publicar `issued`. Mismo hash = no-op; hash distinto = conflicto/revisión, nunca reemplazo. El pago/webhook siempre prevalece.
- **Pre-barrera:** fallos locales sin POST → `ISSUE_FAILED` + `failed` (o `releaseToReady` si es transitorio y queda margen antes de `acceptance_deadline`). `QUEUED/ASSESSING` **nunca** pasan a `UNKNOWN` por temporizador.
- `acceptance_deadline = commandValidUntil − startMargin`. Un `READY` vencido (`findExpiredBeforeStart`) se cierra de forma segura: `QUEUED→ISSUE_FAILED` + `failed` + job `DONE`.
- Sin PII/QR/secretos en logs, eventos, métricas ni mensajes de error. Dinero en centavos `long`; instantes UTC con el `Clock` inyectado.
- Flags/propiedades (las enlaza el frente B en `AsyncIssuanceConfig`; los demás solo las leen vía `@ConditionalOnProperty`): `app.payments.codi.async-issuance.enabled`, `.worker.enabled` (default true), `.max-in-flight-global`, `.max-in-flight-per-clinic`, `.queue-cap-global`, `.queue-cap-per-clinic`, `.lease`, `.start-margin`, `.min-delivery-margin`, `.shutdown-wait`.
- Migraciones nuevas (únicas permitidas, en este orden): A = `V20261215_1410__payments_codi_async_issuance.sql`; D = `V20261215_1420__automation_payment_progress.sql` (solo si hace falta). **No** migrar `expires_at` a TIMESTAMPTZ. Validar con `python3 tools/migrations/check_migrations.py`.

## 4. Reparto de archivos (cada archivo tiene UN dueño; lo que necesites de otro frente va en «Pedidos a otros frentes» del informe)

### Frente A — Persistencia y estados (rama `CLINYA-3-h3-a-persistencia`, base de datos prefijo `h3a_`)
Migración `V20261215_1410` (CHECK de `payment_intents.status` + `QUEUED`; tablas `payments.payment_issuance_jobs` e `payments.payment_issuance_receipts`; índices `READY(available_at)`, `LEASED(lease_until)`, índice parcial de intent vivo coherente con `QUEUED`; ajustar índice de expiración para no convertir `QUEUED/ASSESSING` en vencidos).
`JdbcIssuanceJobStore`, `JdbcIssuanceReceiptStore` (nuevos), `JdbcIssuanceStore` (`createIntent` respeta `intent.status()` en lugar del literal `'ASSESSING'`; implementa `findById` y `markIssuedFromUnknown`), `PaymentIntentTransitions`/su prueba (ya con `QUEUED`), mapeadores que enumeren estados (`JdbcPaymentIntents`, etc.),
B12: `PaymentJobsService`, `PaymentJobsStore`, `JdbcPaymentJobsStore` (`QUEUED` nunca se cierra por edad; `ASSESSING` huérfano solo si su job no tiene lease vigente; `ISSUING` se mide desde `call_started_at` y B12 respeta el lease; usa `closeOrphan`), `AsyncIssuancePersistenceConfig` (beans de los dos stores, siempre activos), script `tools/migrations/payments_codi_async_issuance_schema_test.sh`, ITs con BD real (`PAYMENTS_IT_JDBC_*`).
Prohibido: `CodiIssuanceService`, listeners, `PaymentJobsConfig`, Automation.

### Frente B — Emisión: aceptación y worker (rama `CLINYA-3-h3-b-emision`, prefijo `h3b_`)
`async/IssuanceAcceptanceService` (implementa `IssuanceAcceptancePort`), `async/IssuanceWorker` (procesa un trabajo; reutiliza/extrae de `CodiIssuanceService` lo que haga falta **sin cambiar el comportamiento de `handle`**), `CodiIssuanceService` (solo extracción compartida), `PaymentEventIds` (propósito `queued`), `IssuanceReasons`/`IssuanceOutcomes` nuevos códigos si hacen falta,
infra: `AsyncIssuanceConfig` (enlaza propiedades → `AsyncIssuanceSettings`; beans de aceptación/worker/ejecutor con tope de concurrencia; `IssuanceWorkerScheduler`: reclamar, heartbeat durante antifraude/`renewHold`, `recoverExpiredLeases`, barrido de vencidos; cierre ordenado con `shutdownWait`), `CodiIssuanceConfig` (solo cableado condicional).
Pruebas unitarias con dobles en memoria de `IssuanceJobStore`/`IssuanceReceiptStore`/`IssuanceStore` (el frente A entrega los JDBC en paralelo; la integración con BD real la corre el supervisor tras fusionar). Matriz mínima: aceptación (commit→ACK, reentrega idempotente, cupo lleno → `IssuanceCapacityExceededException` sin escribir), worker (camino feliz, antifraude bloquea, hold rechazado, crash antes/después de barrera, lease perdido, POST único, 201 tardío en cada guarda, UNKNOWN, shutdown).
Prohibido: stores JDBC, listeners, `HttpPeyClient`, Automation.

### Frente C — Intake de RabbitMQ, Pey y métricas (rama `CLINYA-3-h3-c-mensajeria`, prefijo `h3c_`)
Listeners: `RequestResolvedListener` y `RetryRequestedListener` pasan a `@ConditionalOnProperty(async-issuance.enabled=false, matchIfMissing=true)` (legacy, comportamiento idéntico); nuevos `AsyncRequestResolvedListener`/`AsyncRetryRequestedListener` (`enabled=true`) que llaman `IssuanceAcceptancePort.accept` y hacen ACK solo tras el retorno. Fábrica de contenedor específica de Payments en `PaymentsRabbitConfig` (ack manual o por retorno, `prefetch` bajo, concurrencia fija baja; **sin tocar** la fábrica compartida de `clinerya-messaging`), `IntakeGate`: ante `IssuanceCapacityExceededException` o BD caída transitoria **pausa el contenedor** (sin NACK en bucle, sin DLQ, sin perder el mensaje) y lo reanuda cuando `IssuanceJobStore.stats` baja de cupo; DLQ solo para fallo permanente.
`OutboxRelay` (clinerya-messaging): eventos críticos de órdenes/progreso no quedan `dead` irrecuperables: reintento con backoff + alarma, o estado `dead` recuperable con replay explícito y prueba de agotamiento de los 5 intentos (sin cambiar el comportamiento de las demás rutas).
Pey: `HttpPeyClient` (mapeo 400/429→Unknown; 401/403 Rejected; ver §1), `PeyClientConfiguration` y `PaymentJobsConfig` (solo los valores por defecto de timeouts a 3000/55000/60000, validando `orphan-after`), `generateImage=false` + PNG local desde `qrString` **solo si** `com.google.zxing:core:3.5.4` está en `~/.m2` (lo está) y la respuesta sin imagen se maneja; si no es viable, mantener `generateImage=true` y reportarlo. Hay trabajo a medias de otra sesión en `/home/julio_jcode/Documentos/Clinerya-wt/CLINYA-3` (`PeyQrPng.java`, `HttpPeyClient`, `pom.xml`): **puedes leerlo como pista, no lo edites ni lo asumas correcto**.
Métricas: `MicrometerIssuanceMetrics` (implementa `IssuanceMetricsPort`; etiquetas `provider`, `outcome`, `channel` solamente), bean y pruebas de ausencia de PII en logs/etiquetas.
Prohibido: `CodiIssuanceService`, stores, migraciones, Automation.

### Frente D — Automation: progreso y entrega al paciente (rama `CLINYA-3-h3-d-automation`, prefijo `h3d_`)
`PaymentEventService` (manejar `queued`: inbox por `eventId`; solo si la solicitud sigue `AWAITING_PAYMENT` y coincide intent/intento; mantiene la fase más reciente por `(intentId, attemptNumber)`: un `queued` tardío o repetido tras `issued`/`failed`/`suspended` es no-op; un `issued` posterior cancela el progreso `queued` ya encolado), `PaymentEventListeners` (listener de `PAYMENT_QUEUED_QUEUE`, con la misma política de la fábrica de dominio), `OutboundDispatcher` (revalida fase y expiración justo antes de enviar y en cada reintento; el progreso caduca en `acceptanceDeadline`; WhatsApp **fuera de ventana** exige plantilla aprobada: si falta → mensaje `FAILED` + **una** alerta operativa, nunca texto libre; Telegram igual que hoy; si falla la imagen dentro de ventana, texto completo), textos al paciente («Estamos generando tu QR de anticipo…» distinto de «Estamos verificando tu pago…»), QR vencido o sin margen (2 min) se suprime con alerta.
Migración `V20261215_1420` solo si necesita persistir la fase por intento. Pruebas: dobles del dispatcher/canales; orden `queued→issued`, `issued→queued`, repetidos, terminal antes de enviar; ventana WhatsApp con/sin plantilla; Telegram.
Prohibido: cualquier archivo de `clinerya-payments/**` y de `clinerya-messaging/**`.

## 5. Verificación obligatoria por frente
`export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m`; `mvn -o test -pl <módulos de tu frente> -am -Djacoco.skip=true -Dmaven.test.failure.ignore=true` (revisa los reportes; solo `AppointmentServiceTest.rescheduleAppointment_readsTheAppointmentWithARowLock` puede fallar por ser ajena), y
`mvn -o test -pl clinerya-app -am -Djacoco.skip=true -Dtest='*ArchTest,DomainEventTopologyTest' -Dsurefire.failIfNoSpecifiedTests=false`. ITs con BD real si tocas persistencia (base temporal con tu prefijo vía `_briefs/mkdb.sh`; bórrala al terminar). Informe en `docs/planes/ejecucion/CLINYA-3-H3-<A|B|C|D>.md` (hecho por archivo, pruebas con ROJO→VERDE reales, no ejecutado y por qué, pedidos a otros frentes, mensaje de commit propuesto).

## 6. Orden de fusión (lo hace el supervisor)
A → C → B → D (A y C no dependen entre sí; B usa los puertos del esqueleto; D es independiente). Tras fusionar: IT integrado `AsyncIssuanceFlowIT` (BD real + `HttpServer` lento), E2E con fakepey lento y revisión final.
