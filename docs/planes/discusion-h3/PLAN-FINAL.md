# Plan H3 — emisión asíncrona del QR de anticipo

**Estado:** propuesta para validación del dueño. **Alcance:** solo diseño; no implementa cambios.

## Decisión

Desacoplar la aceptación de `request.resolved(PAYMENT_REQUIRED)` y `payment.retry.requested` de la llamada a Pey. El listener persistirá en una transacción breve el intent `QUEUED`, una fila de trabajo durable y el evento de progreso en outbox; hará ACK únicamente después del commit. Un worker con concurrencia limitada reclama el trabajo y, en una transacción breve justo antes del POST, registra la barrera irreversible `CALL_STARTED` junto con `ISSUING`. No habrá transacción abierta durante HTTP y ningún POST que pudo comenzar se reintentará automáticamente.

La cola existente de Payments más la tabla de trabajos en PostgreSQL es suficiente para esta escala: cupos globales y por `clinic_id` se reservan atómicamente en DB. No se añadirán bridge ni colas/routing por clínica sin evidencia de que se requiera aislamiento en el broker. `sendAsync` puede evitar ocupar un hilo por espera de red, pero no es en sí una cola durable ni resuelve recuperación/deduplicación; se elige persistencia + worker, con cliente HTTP sincrónico o async detrás del mismo bulkhead. Hilos virtuales son una optimización posible, no garantía de capacidad.

El listener actual espera a `CodiIssuanceService.handle` y este emite antes de regresar (`RequestResolvedListener.java:32-41`; `CodiIssuanceService.java:110-125,257-304`). H1 configura 3 s conexión, 15 s lectura y 20 s total (`PeyClientConfiguration.java:19-28`); propuesta inicial H3: total 60 s y límites de conexión/lectura coherentes. Solo los workers soportan esa latencia. Pey es producción-solo: toda prueba será local/fake; nunca se llamará a Pey real sin confirmación expresa del dueño.

## Base comprobada

- El servicio ya separa transacciones cortas y llamadas externas (`CodiIssuanceService.java:41-51`). Hoy el resultado ambiguo va a `UNKNOWN/suspended`; éxito persiste QR/IDC y publica `issued` (`CodiIssuanceService.java:307-356`). B12 convierte `ISSUING` huérfano en `UNKNOWN` (`PaymentJobsService.java:134-145`); `orphan-after` default PT3M y su validación están en `PaymentJobsConfig.java:46-49,61-93`.
- El CHECK de intents enumera estados y `expires_at` ya es `TIMESTAMPTZ` (`V20261209_2100__payments_intents_and_fraud_reviews.sql:25-48`; ampliación `V20261212_1100__payments_m_unknown.sql:51-60`). La migración H3 agregará `QUEUED`, sin cambiar `expires_at` ni su tipo. La última migración conocida es `V20261215_1300__automation_openrouter_provider.sql`; el nombre H3 debe ser posterior.
- Comandos se deduplican con `consumed_commands`; replay actual no reanuda `ISSUING` ciegamente (`CodiIssuanceService.java:53-62,156-174`; `JdbcIssuanceStore.java:31-43,99-119`).
- Cola durable propia Payments ya existe para ambos tipos de orden (`PaymentsRabbitConfig.java:25-36,49-69`); la fábrica Rabbit usa reintentos y DLQ, pero no fija prefetch/concurrencia (`RabbitListenerRetryConfig.java:15-24,29-46,64-75`). El outbox marca `dead` tras cinco fallos atribuibles y continúa (`OutboxRelay.java:14-24,37-38,111-125`): H3 debe resolver esa brecha antes de depender de órdenes/outbox para aceptar trabajo.
- Automation consume `issued` por intent, valida intento/expiración y encola texto e imagen (`PaymentEventService.java:113-147`). El dispatcher impone ventana WhatsApp de 24 h y plantilla; si falta la plantilla actual marca el mensaje fallido (`OutboundDispatcher.java:109-128`); imagen fallida cae a texto (`:131-144`).

## Diseño: aceptación, worker y estados

### Aceptación durable y backpressure

En una sola TX: deduplicar por comando, verificar solicitud/hold, reservar cupo global y de clínica, crear intent `QUEUED` + trabajo `READY` + outbox de `payment.codi.queued.v1`; commit y luego ACK. En fallo de DB no ACK: Rabbit reentrega y la deduplicación evita duplicar. Configurar manual ack, `prefetch` bajo y concurrencia fija del listener; el listener nunca espera a Pey. La cola compartida atiende clínica y global; el worker limita por cupo reservado y no consume cupo global de manera que una clínica monopolice los slots.

Al agotarse cupos/DB, el intake pausa la entrega **antes de invocar el listener** (o mantiene el mensaje durable sin ACK mediante un mecanismo con backoff y límite de unacked); no debe expresar saturación como excepción al listener compartido. La fábrica actual reintenta tres veces y luego publica en DLQ con `defaultRequeueRejected=false` (`RabbitListenerRetryConfig.java:29-46,64-75`), por lo que H3 debe usar una fábrica/política específica para Payments que difiera/reencole transitorios sin pérdida; DLQ queda para fallo permanente y tiene alarma + replay operativo. No NACK en bucle ni mandar saturación normal a DLQ. Rabbit mantiene límites con `reject-publish` y sin TTL/drop-head; calibrar capacidad y alarmas con operación. Para outbox con errores por evento, cambiar la política del relay de modo que eventos críticos de órdenes/progreso permanezcan reintentables con backoff y alarma hasta entrega, o queden en estado `dead` recuperable mediante replay operativo explícito. Dueño Payments debe acusar alarma, reconciliar `dead` por eventId y restaurarlo antes de `acceptance_deadline`; si ya venció, cerrar solicitud/hold explícitamente en H2, sin emitir tardíamente. No se declara drenado mientras existan eventos críticos `dead`. Prueba obligatoria: agotar los cinco intentos actuales y demostrar reintento/replay, job único o cierre visible; nunca dejar orden sin job y sin resultado terminal.

Tabla propuesta `payments.payment_issuance_jobs`: `intent_id` PK/FK; estado `READY/LEASED/CALL_STARTED/DONE/NEEDS_REVIEW`; `available_at`, lease owner/expiry/generation, contador, timestamps de llamada, deadline, cota renovada del hold, caducidad QR y código seguro de error. Snapshot inmutable del comando: tipo, commandId, clinicId, requestId, intentId, holdId, staffId, intento, importe, `command_valid_until`, canal, máximo de reemisiones y HMAC/kid de paciente. Sin teléfono/nombre/QR en la fila. Validar snapshot contra intent al recuperar; discrepancia => revisión y alarma, nunca POST. Reclamar lotes pequeños con `FOR UPDATE SKIP LOCKED`; leases y CAS/fencing bloquean workers obsoletos.

El flujo hace preflight/antifraude y renovación de hold sin transacción abierta. Antes de Pey, una TX verifica lease y elegibilidad; confirma `ASSESSING→ISSUING` y `LEASED→CALL_STARTED`. Solo tras commit se puede enviar exactamente un POST. Un crash después de la barrera queda incierto incluso si el socket aún no abrió. Respuesta 201 tardía se guarda primero en un **recibo de respuesta durable separado** (o tabla de evidencia append-only) asociado a intent y job, bajo lock/CAS, aunque el intent ya haya avanzado; contiene IDC, `qrString` cifrado, expiración, fecha y hash. La expiración se calcula desde `call_started_at + expirationSeconds` (o desde el límite anterior si el contrato devuelve una expiración absoluta documentada); nunca desde la recepción tardía del 201. La referencia pública de creación no documenta fecha absoluta en la respuesta. Persistir este límite conservador en el recibo y suprimir la entrega si la vigencia restante no supera el margen operacional. No reemplaza estado ni se expone al paciente por sí solo. Una transacción posterior decide `ISSUED` + outbox solo si la solicitud/hold siguen activos, el QR tiene margen y no hay pago concurrente; en caso contrario conservar evidencia y abrir conciliación inmediata. El pago/webhook prevalece y no se retrocede estado.

### Cotas y renovación H2

Separar `command_valid_until` (original, inmutable), `acceptance_deadline` (último momento para iniciar preflight/renovación), `renewed_hold_expires_at` (confirmación efectiva de Agenda) y `qr_expires_at` (Pey). La renovación pide `now + qrTtl + margen`; solo un recibo confirmado de Agenda autoriza POST y H2 debe aplicar CAS por `requestId + holdId + activeIntentId + attemptNumber`, estando aún `AWAITING_PAYMENT`, y reflejar el vencimiento en el dato usado por la cita. Si CAS pierde, respuesta es incierta o falta margen, cerrar seguro antes de barrera y liberar hold por flujo coordinado. No extender solo Payments ni copiar vencimientos ciegamente. No llamar Pey si el hold no cubre TTL y margen de entrega. `orphan-after` debe ser mayor que timeout total + margen de persistencia/reconciliación y compatible con renovación/hold; medirlo desde `call_started_at` para la llamada, no desde edad de lease. Hold no vence mientras hay emisión elegible: renovar antes de barrera o terminar pre-barrera; para todo POST iniciado, conservar la cota acordada hasta resolver o escalar, sin liberar el hold por simple lentitud.

### Máquina de estados (transiciones H3)

| Estado | Transición permitida | Condición |
|---|---|---|
| creación | `QUEUED` | Commit conjunto intent+job+outbox. |
| `QUEUED` | `ASSESSING` | Worker gana lease; recuperación segura pre-POST. |
| `QUEUED` | `ISSUE_FAILED` | Deadline/hold/datos impiden emitir; ningún POST. |
| `ASSESSING` | `ISSUING` | CAS de H2 confirmó renovación y commit de barrera `CALL_STARTED`. |
| `ASSESSING` | `ISSUE_FAILED` | Antifraude/validación/hold rechaza antes de POST. |
| `ISSUING` | `ISSUED` | Respuesta completa IDC+`qrString`, vigencia suficiente y guards. |
| `ISSUING` | `UNKNOWN` | Timeout, reset, crash, respuesta incompleta o status sin garantía documental de no creación. |
| `ISSUED` | `RISK_PENDING/EXPIRED/CANCELLED` | Reglas vigentes de pagos/expiración. |
| `UNKNOWN` | `ISSUED/ISSUE_FAILED/REVIEW_REQUIRED/RISK_PENDING` | Solo evidencia concluyente y CAS; webhook/pago tiene prioridad. |

Prohibir `UNKNOWN→ISSUING`, `CALL_STARTED→READY`, reuso de intent para nueva emisión y temporizador `QUEUED/ASSESSING→UNKNOWN`. Rechazo HTTP posterior al POST no es `ISSUE_FAILED` salvo garantía escrita de Pey de que no creó cargo; por ello, el mapeo actual de `HttpPeyClient` (`400/429/401/403 → Rejected`, `:83-88`) debe revisarse y esos códigos quedan en `UNKNOWN` hasta contar con esa garantía. Mantener demás transiciones existentes, incluidos pagos tardíos. Los mensajes `issued/failed/suspended` conservan contrato; H3 añade `queued` idempotente por `(intentId, attemptNumber)`. Eventos legacy ya encolados se consumen con su handler actual: `ISSUING` legado nunca se reenvía; reconciliar por B12. En despliegue mixto, no dejar que un binario antiguo procese `QUEUED` ni habilitar worker hasta que todas las instancias soporten el estado.

## Pey, reintentos y timeouts

Consulta GET de documentación pública, no API de producción. `POST /codi/qr` lista 201/400/429/500/503, sin documentar clave/campo de idempotencia ni garantía de no creación para errores: [Crear QR CoDi](https://docs.pey.mx/docs/api/create-qr/). La consulta GET es `/transaction/codi/qr/:id`, parte del IDC conocido; `externalMetadata` solo describe metadata adjunta que vuelve en respuestas de transacción, no búsqueda por intent: [consulta de transacciones](https://docs.pey.mx/docs/api/get-co-di-qr-transactions/), [respuesta de metadata](https://docs.pey.mx/docs/types/metadata-response/). El webhook se dispara al recibirse pago, contiene `codiQrId` y permite pagos repetidos antes de expirar; no es callback de QR listo: [webhook CoDi](https://docs.pey.mx/docs/webhooks/codi/qr/).

Por tanto un POST como máximo por intent. No reintentar automáticamente tras cualquier resultado ambiguo, incluso 429/5xx, hasta recibir garantías por escrito y pruebas contractuales de Pey. Consultar webhook/inbox cuando aparezca pago; sin IDC no hay lookup documentado para recuperar QR. Guardar evidencia y crear caso operador; no crear nuevo intent/QR hasta descartar que el anterior siga cobrable. Preguntar a Pey por idempotencia, lookup por metadata y semántica de códigos. Configurar timeout total inicial PT60S en workers; la espera larga ocupa capacidad acotada, no Rabbit ni una conexión/tx DB. `generateImage=false` y render local PNG solo si el contrato de respuesta lo valida; `qrImage=null` con IDC+`qrString` completos no es respuesta incompleta.

## Entrega al paciente

Tras aceptación enviar progreso “Estamos generando tu QR de anticipo…” distinto de “Estamos verificando tu pago…”, que queda para `UNKNOWN`. Automation aplica CAS solo si `AWAITING_PAYMENT` y coinciden intent/attempt; inbox deduplica. Mantiene fase/proyección más reciente por `(intentId, attemptNumber)`: `queued` solo crea progreso si no se adoptó ya `issued`; un `issued` posterior cancela también el mensaje `queued` ya encolado, y un `queued` tardío/replay es no-op. El dispatcher revalida fase y expiración antes de enviar y en cada reintento. El progreso tiene `expiresAt=acceptance_deadline`; terminal/`issued` cancela todo progreso pendiente. WhatsApp dentro de ventana: texto normal. Fuera de ventana: usar plantilla aprobada. **Fuera de ventana WhatsApp**, el rollout requiere plantilla aprobada y probada que transporte el contenido de progreso o QR: el QR debe incluir datos utilizables y su imagen/medio compatible, mediante parámetros/medio soportados por la integración. La ruta actual de plantilla manda parámetros, no la imagen del reply (`OutboundDispatcher.java:113-127`); el fallback imagen→texto solo corre dentro de ventana (`:131-144`). Si no se puede entregar texto y QR utilizable de forma aprobada, no habilitar entrega fuera de ventana: marcar `FAILED`, emitir una alerta operativa una vez y conservar la orden/pago; nunca enviar texto que sugiera QR utilizable ni texto libre. Telegram usa el sender existente. Confirmado `ISSUED`, entregar texto con importe y caducidad más QR PNG; outbox persistente y clave `(intentId, attemptNumber, tipo)` previenen duplicados de aplicación. Si falla imagen dentro de ventana, seguir con texto completo como hoy. Si QR caduca o no queda margen operacional (propuesta 2 min, calibrar), suprimir texto e imagen, alertar y conciliar; no emitir reemplazo mientras el QR anterior pueda cobrarse. Timeout incierto del canal no garantiza exactly-once: guardar intento/resultado y aplicar política de reintento acotada sin regenerar QR.

## Capacidad, saturación y cierre

Cupos iniciales de piloto sujetos a capacidad de Pey: 4 llamadas globales y 1 por clínica, cola 100 trabajos global/10 clínica; ajustar por medición y contrato de rate limit. Cupo agotado pausa intake de anticipo de manera reintentable, jamás descarta evento ni bloquea otras clínicas. Prefetch Rabbit inicial 1–4 y listener concurrencia fija baja; workers separados. Métricas de backlog Rabbit, outbox y tabla; alarmas 70/90%, sin TTL/drop-head. Al saturarse Pey (429/latencia alta), no escalar automáticamente; mantener límite, registrar resultado ambiguo como `UNKNOWN` cuando POST ya pudo llegar, pausar nuevas emisiones y alertar. Antes de barrera reprogramar solo fallas locales demostrablemente sin POST.

Shutdown ordenado: dejar de aceptar/reclamar, permitir terminar hasta `shutdown-wait` menor que timeout total; liberar con CAS solo `LEASED` sin barrera. `CALL_STARTED` sin resultado queda `UNKNOWN`/reconciliación, nunca `READY`. Con lease expirado, sucesor requiere nueva generación; ningún worker vencido puede enviar POST.

## Migración, rollout y reversa

Migración Flyway aditiva `clinerya-app/src/main/resources/db/migration/V20261215_1410__payments_codi_async_issuance.sql` (confirmar que el timestamp siga posterior a `V20261215_1300` al implementar): ampliar CHECK de status con `QUEUED`, tabla de trabajo/evidencia, índices y constraints; no alterar tipo `expires_at`. Preflight informa/bloquea datos incompatibles. No transformar `ISSUING` legacy en `READY`.

Flags: `app.payments.codi.async-issuance.enabled=false` raíz, `worker.enabled`, límites por clínica/global. Root apagado: listener nuevo no cae a síncrono; conserva mensajes sin ACK o pausa consumo. Worker apagado con root activo: aceptar solo mientras haya capacidad durable, guardar READY y alertar backlog. Rollout: (1) acordar H2 CAS/renovación y política Pey; (2) migración aditiva y versión compatible de Payments/Automation con flags apagados; (3) preparar outbox con reintento recuperable y listener Payments con manual ack/prefetch y política transitoria específica separada de la fábrica compartida; (4) apagar/drenar consumidores antiguos de forma coordinada y verificar colas/eventos; (5) habilitar intake sin worker, validar intents/jobs/progreso; (6) activar worker con 1 clínica/cupos mínimos, observar y ampliar gradualmente.

Reversa: pausar intake/worker; dejar `QUEUED/READY` durable y resolver o cerrar cada hold antes de restaurar ruta anterior; reconciliar cada `CALL_STARTED/UNKNOWN`. No desplegar binario que desconozca `QUEUED` mientras existan esos intents o mensajes. Mantener esquema aditivo/outbox y flags; no borrar colas/datos ni reemitir automáticamente. Respetar las guardas de transición de `AppointmentRequest` de H2 y no pisar cambios de `CLINYA-3-h2-estados-anticipo`.

## Observabilidad

Micrometer: profundidad y edad del trabajo, backlog de Rabbit/outbox, en vuelo, pausa/rechazo de cupo, recuperación de leases, timer de `createCharge`, contador por resultado (incluido `UNKNOWN`), edad de UNKNOWN, expiración/fallo de entrega y profundidad DLQ. Etiquetas de cardinalidad acotada: `provider`, `outcome`, `channel`; nunca clínica, intent, paciente, UUID. Logs solo códigos cerrados, estado y correlación protegida; sin teléfono, QR, token, headers, payload ni mensaje libre de excepciones. Alertar por cualquier UNKNOWN, outbox crítico `dead`, DLQ, cola envejecida, pausa prolongada, expiración de entrega y saturación sostenida; runbook con dueño Payments, replay seguro solo pre-barrera y cierre H2 antes del deadline.

## Pruebas TDD: matriz exigida

Solo unitarias, `HttpServer` local que simule respuesta lenta, timeout sin respuesta, reset de socket, cuerpo 2xx incompleto y status ambiguo (comprobando el número exacto de POST), IT PostgreSQL vía `PAYMENTS_IT_JDBC_URL/USER/PASSWORD` (documentadas en `CodiIssuanceFlowIT.java:67-75,97-100`), arquitectura `*ArchTest`, `DomainEventTopologyTest` y E2E con fakepey lento. No ejecutar Docker ni API/cobro real. Incluir marcadores de secreto/teléfono/QR en respuesta y excepción y probar ausencia en logs; comprobar que métricas solo etiquetan `provider/outcome/channel`.

| Caso | Esperado |
|---|---|
| Pey tarda 55 s | Listener ACK tras commit; worker sigue; un QR válido se entrega. |
| Timeout/reset/2xx incompleto/429/5xx luego del POST | Un POST, `UNKNOWN`, evidencia/caso; nunca reintento automático. |
| Antifraude/hold/datos fallan antes de barrera | `ISSUE_FAILED`, cero POST y liberación coordinada. |
| Crash antes/después de barrera | Antes: recuperar sin POST previo; después: UNKNOWN/revisión, jamás retry. |
| 201 tardío sin expiración absoluta vs B12/webhook/pago | Expiración conservadora anclada a `call_started_at`; recibo durable; CAS no retrocede estado, pago prevalece; si el margen se agotó, suprimir QR y alertar. |
| Clínica A llena, B disponible; luego cupo global lleno | A pausa y B sigue; global pausa todos sin perder órdenes. |
| Outbox crítico agota cinco intentos | `dead` visible/recoverable, alarma y replay deduplicado antes del deadline o cierre explícito; job único o terminal explícito. |
| Listener DB down / Rabbit reentrega / duplicado de comando | Sin ACK antes del commit; reentrega crea un solo intent/job/outbox. |
| Shutdown durante HTTP lento + segundo worker | No se duplica POST; `CALL_STARTED` revisable; lease sin barrera recuperable con fencing. |
| WhatsApp dentro de ventana | Texto progreso y luego texto+QR; imagen fallida cae a texto. |
| WhatsApp fuera de ventana con plantilla / sin plantilla | Plantilla aprobada / estado FAILED + una alerta, nunca texto libre. |
| Telegram / evento repetido queued o issued | Sender existente; una fila lógica por clave idempotente. |
| QR vence antes de envío o retry; queued llega tras terminal | Supresión completa y alerta; sin contacto, sin reemisión. |
| `issued` llega antes que `queued` o queued se reproduce tras adopción | `issued` cancela progreso; fase más reciente suprime queued tardío; una sola entrega QR. |
| Saturación o DB transitoria | Intake se pausa/difiere fuera de la excepción reintentable del listener compartido; no invoca Pey, mensaje durable vuelve al intake al recuperar cupo; alarmar DLQ permanente. |
| Estado/flag mixto con mensajes legacy | Handler compatible; sin fallback síncrono ni `QUEUED` hacia binario antiguo. |

## Fases, archivos y tamaño

| Fase | Superficies verificadas / resultado | Tamaño |
|---|---|---|
| 0. Contratos | Acordar renovación CAS H2, rate limit/idempotencia Pey, deadline de cola, plantillas y cierre. H2 no debe perder guards de `AppointmentRequest.java:135-181`. | S |
| 1. Persistencia/estados | Migración nueva; `PaymentIntentStatus.java:14-36`, `PaymentIntentTransitions.java:38-61`, `JdbcIssuanceStore.java:31-84,121-179`; stores propuestos de jobs/recibos. | M |
| 2. Outbox/intake/worker | `RequestResolvedListener.java:32-41`, `RetryRequestedListener.java`, `CodiIssuanceService.java:110-125,219-356`, `OutboxRelay.java:14-38,105-132`, `RabbitListenerRetryConfig.java:64-75`, `PaymentsRabbitConfig.java:25-69`; ACK post-commit, dead recuperable, lease/fencing/bulkhead/shutdown. Sin bridge ni topología por clínica. | L |
| 3. UX/canales | `PaymentEventService.java:93-164`, `QueuedMessage.java:12-22`, `OutboundDispatcher.java:79-160`, evento `PaymentCodiQueuedEvent` y outbox. Política plantilla sin plantilla definida arriba. | M |
| 4. Pey/medición | `PeyClientConfiguration.java:19-29`, `HttpPeyClient.java:27-30,69-96`, `PaymentJobsConfig.java:96-101`; renderer PNG/métricas/runbook nuevos. | M |
| 5. Pruebas/rollout | `CodiIssuanceServiceTest`, `RequestResolvedListenerTest`, `JdbcIssuanceStoreIT`, `HttpPeyClientTest`, `CodiIssuanceFlowIT`, `PaymentsIsolationArchTest`, `AutomationIsolationArchTest`, `DomainEventTopologyTest`; fakepey y despliegue gradual. | L |

Estimación revisada: **8–12 días de ingeniería**, más dependencias y piloto/observación; incertidumbre principal: cambio/revisión de política recuperable del outbox, contrato H2 y coordinación de rollout. No es una promesa de calendario.

## Riesgos, supuestos y decisiones para el dueño

Sin idempotencia de Pey, una respuesta perdida obliga a revisión manual; diseño prioriza evitar doble cobro sobre retry. CoDi admite pagos múltiples al mismo QR antes de caducar (webhook Pey), así que jamás se reemplaza por emisión automática mientras siga cobrable. Supuestos: PostgreSQL es DB Payments; outbox comparte commit con job; QR es canal activo; H2 puede confirmar renovación mediante CAS.

Decisiones: aceptar PT60S y cupos iniciales 4 global/1 clínica; definir máximo de espera/backlog antes de cerrar hold; aprobar texto/plantillas de progreso y QR para WhatsApp fuera de ventana; definir operador/SLA de UNKNOWN y retención de eventos `dead`/DLQ; completar H2 antes del rollout; autorizar, si se desea, pedir a Pey respuesta escrita (sin pruebas reales). La ausencia actual de plantilla queda fijada: mensaje `FAILED` y una alerta, nunca texto libre fuera de ventana.
