# Revisión ronda 1 (Luna 6)

Todas las rutas de código citadas son de `origin/integraciones-y-pruebas`. La sección 1 verifica el estado actual del código; las secciones 2 y 3 señalan riesgos del diseño propuesto.

## 1. Verificación de afirmaciones

| id | veredicto | evidencia (ruta:línea) | nota |
|---|---|---|---|
| E7 | CORRECTA | `TicketService.java:62-78,136-196`; `V1__init_schema.sql:465-483` | `registerTicket` exige usuario con permiso y sesión abierta; el ticket no tiene llave de pago en el esquema actual y el evento usa UUID aleatorio. `cash_session_id` es `NOT NULL` en `:471`. |
| E8 | CORRECTA | `OnlineBookingService.java:118-134`; `SlotHold.java:23-33` | Un hold `CONSUMED` ya no satisface `isActiveAt`; el reintento falla. |
| E10 | CORRECTA | `JdbcAppointmentRequestRepository.java:28-37,49-55`; `V60__automation_appointment_requests.sql:33-36` | El upsert pisa el estado sin CAS; el barrido solo busca `PENDING` y `OPTIONS_PROPOSED`. |
| CHECK de `payment_intents` sin `UNKNOWN` | CORRECTA | `V20261209_2100__payments_intents_and_fraud_reviews.sql:36-40` | La restricción actual rechaza `UNKNOWN`. |
| Índices únicos actuales de intents y `fraud_reviews` | CORRECTA, con límite | `V20261209_2100__payments_intents_and_fraud_reviews.sql:50-59,97-102` | Hay unicidad por solicitud/intento, `pey_charge_id`, `pey_transaction_id` y correlaciones de fraude. El índice parcial de un intent vivo aún no existe: se propone dentro de M-casos. |
| Índices únicos de la bandeja webhook | CORRECTA | `V20261209_2200__payments_pey_webhook_inbox.sql:9-32` | `webhook_id` es PK y existe unicidad parcial por `(transaction_id, event_type)` para filas no duplicadas. |
| Outbox escribe en la misma transacción | PARCIAL | `V56__domain_event_outbox.sql:1-4`; `OutboxDomainEventPublisher.java:31-45`; `JdbcOutboxStore.java:34-38`; `TransactionalTicketUseCase.java:22-25` | El patrón existente participa en la transacción del negocio cuando se invoca desde un caso de uso transaccional y usa el mismo datasource. B8 de Payments aún no está implementado, así que falta verificar esa condición en sus consumidores. |

## 2. Hallazgos

### DEP-01 · ALTA · Dependencias

- **Qué está mal:** B6, en Fase 1, necesita poder escribir `UNKNOWN` y aplicar la protección de un solo intent vivo. M-casos añade ambos elementos, pero está asignada a B14/B11 en Fase 2. Con el esquema actual, la base rechaza `UNKNOWN`; sin el índice, dos ejecuciones pueden abrir intents vivos concurrentes.

- **Escenario de falla:** B6 recibe un timeout ambiguo de Pey, intenta guardar `UNKNOWN` y la transacción falla por el `CHECK`. Si el consumidor reintenta, puede repetir la emisión. Una carrera de dos `request.resolved` también puede crear intents vivos si B6 aún no tiene el índice.

- **Evidencia:** `V20261209_2100__payments_intents_and_fraud_reviews.sql:36-40,50-59`; plan §5 fila M-casos y §8 fila B6.

- **Cambio propuesto al plan (texto exacto: sección, tabla, fila):** §5, fila M-casos: «Separar `M-unknown` (ampliar CHECK con `UNKNOWN` e índice parcial de un intent vivo; Fase 0, antes de B6) de la tabla de casos, que permanece en M-casos para B14/B11». §8, fila B6, “Depende de”: «M-unknown».

### CON-01 · ALTA · Concurrencia y atomicidad

- **Qué está mal:** D-2 serializa `renewHold`, pero liberar el hold no usa el mismo bloqueo; además, el repositorio actual hace upsert de estado sin condición. El bloqueo por médico solo protege a las rutas que lo toman.

- **Escenario de falla:** `renewHold` y `releaseHold` leen el hold `ACTIVE`. La liberación escribe `RELEASED`; después, la renovación guarda su copia antigua `ACTIVE` con una nueva vigencia. Se revive el hold y puede bloquear un horario que ya se liberó.

- **Evidencia:** `OnlineBookingService.java:107-110,121-127`; `JdbcSlotHoldRepository.java:24-28,59-63`. `releaseHold` no toma el bloqueo; `save` reemplaza `status` y `expires_at` sin CAS.

- **Cambio propuesto al plan (texto exacto: sección, tabla, fila):** §6, agregar fila E13: «`renewHold` vs `releaseHold`/`bookHeldSlot`/expiración: todas las mutaciones toman el mismo bloqueo por médico y ejecutan CAS de `ACTIVE` a su estado final; ningún upsert puede revivir un hold `RELEASED` o `CONSUMED`».

### CON-02 · ALTA · Concurrencia y atomicidad

- **Qué está mal:** La solución E8 solo dice que A5 trate como éxito una solicitud que ya esté `BOOKED`. No cubre el caso en que Agenda haya confirmado el booking y el estado `BOOKED` de Automation no haya quedado confirmado. No se exige que ambas escrituras y su outbox compartan una transacción ni que Agenda pueda recuperar el booking por `holdId`.

- **Escenario de falla:** Agenda consume el hold y crea la cita; luego falla la escritura de Automation o su outbox. Al reintentarse `confirmed`, la solicitud aún parece pendiente, pero `bookHeldSlot` rechaza el hold `CONSUMED`. A5 puede abrir falsamente `SLOT_LOST` aunque la cita exista.

- **Evidencia:** `OnlineBookingService.java:123-134`; `AppointmentRequestService.java:152-163`; `SlotHold.java:11-20` no conserva el id de la cita creada.

- **Cambio propuesto al plan (texto exacto: sección, tabla, fila):** §8, fila A5, “Notas de aceptación”: «Booking, cambio a `BOOKED` y outbox deben confirmar en la misma transacción; además, `bookHeldSlot(holdId)` devuelve la cita existente si ese hold ya fue consumido por esta misma operación. Emitir `SLOT_LOST` solo tras probar que no existe esa cita».

### ALG-01 · ALTA · Algoritmos

- **Qué está mal:** E3 decide la carrera por quién procesa primero, pero no fija cómo distinguir un pago realizado antes de `expires_at` cuyo webhook se procesa después. El timestamp firmado del webhook indica cuándo se emitió la notificación, no necesariamente cuándo se pagó.

- **Escenario de falla:** El paciente paga a las 11:59:59, el webhook se guarda antes del vencimiento, pero B8 se retrasa. El job de expiración gana a las 12:00 y cambia el intent a `EXPIRED`; al procesarse, el pago válido termina como `LATE`, sin confirmación automática.

- **Evidencia:** `PeyWebhookFields.java:7-12` no lee `paidAt`; `PeyWebhookService.java:54-66` almacena el timestamp de la cabecera; el contrato antifraude sí requiere `paidAt` en `fraud-assessment-requested.schema.json:86-92`.

- **Cambio propuesto al plan (texto exacto: sección, tabla, fila):** §6, fila E3: «La elegibilidad se decide con `paidAt` verificado contra `expires_at`, no con el orden de workers ni con `webhook_timestamp`. Conservar y procesar primero los webhooks recibidos antes del vencimiento; si el proveedor no entrega `paidAt`, consultar su registro de transacción antes de clasificar `LATE`».

### IDE-01 · ALTA · Idempotencia

- **Qué está mal:** El índice `(appointment_request_id, attempt_number)` no vincula una entrega de `request.resolved` con el intent que creó. El plan no define cómo impedir que un replay antiguo se interprete como una nueva solicitud de intento.

- **Escenario de falla:** Se crea el intento 1, falla la emisión de forma definitiva y se registra `ISSUE_FAILED`. Luego llega por DLQ el mismo `request.resolved`; si B6 calcula el siguiente número de intento, crea el intento 2 y emite otro cobro sin una solicitud nueva del paciente.

- **Evidencia:** `V20261209_2100__payments_intents_and_fraud_reviews.sql:50-53`; `AppointmentRequestResolvedEvent.java:11-22` contiene `eventId`; su productor lo genera en `AppointmentRequestService.java:266-269`.

- **Cambio propuesto al plan (texto exacto: sección, tabla, fila):** §6, fila E5: «Payments registra `source_event_id` de `request.resolved` con índice único y recupera el intent asociado ante replay. Un reintento legítimo requiere un comando nuevo con idempotency key propia; nunca se deduce un nuevo intento de reenviar el evento anterior».

### IDE-02 · ALTA · Idempotencia y conciliación financiera

- **Qué está mal:** M-casos describe campos para identificar pagos duplicados, pero no una restricción única de caso por transacción ni una representación contable de cada transacción realmente liquidada. El intent solo tiene un `pey_transaction_id`; Accounting recibe `PaymentRegisteredEvent`.

- **Escenario de falla:** Dos transacciones distintas liquidan el mismo cobro. El primer pago genera ticket y asiento; el segundo queda como caso. Si se reproduce el segundo webhook, se pueden abrir dos casos y tramitar dos devoluciones. Mientras tanto, el banco refleja dos cobros y Accounting uno.

- **Evidencia:** `V20261209_2100__payments_intents_and_fraud_reviews.sql:25-28,58-59`; `JournalEntryService.java:120-170`; plan §4, párrafo de segundo pago, y §5, fila M-casos.

- **Cambio propuesto al plan (texto exacto: sección, tabla, fila):** §5, fila M-casos: «Añadir unicidad por transacción Pey y un ledger inmutable de todas las transacciones liquidadas, incluido pago duplicado/tardío, con monto, moneda, pago y devolución. Cada transacción debe llegar a conciliación/Accounting una sola vez —a ingreso o cuenta transitoria según decisión contable—; el caso de revisión no sustituye el asiento financiero».

### ALG-02 · ALTA · Algoritmos y fiscal/contable

- **Qué está mal:** El alcance cobra anticipos, pero D7 difiere la reclasificación a 21100. El código contable elige entre ingresos por servicios y anticipos según `fullyPaid`; el registro genérico de ticket inicia `fullyPaid=true` y solo recalcula contra una cotización.

- **Escenario de falla:** B10 registra un anticipo para una solicitud sin cotización y deja `fullyPaid=true`. Accounting acredita `41000` como ingreso por servicios, aunque la cita aún no se presta. El estado financiero y la conciliación del anticipo quedan mal clasificados.

- **Evidencia:** `TicketService.java:111-134`; `JournalEntryService.java:147-155`; `PaymentRegisteredEvent.java:15-26`; plan §1, backlog D7.

- **Cambio propuesto al plan (texto exacto: sección, tabla, fila):** §8, fila B10: «Para el anticipo de una cita futura, emitir `fullyPaid=false` y acreditar la cuenta de anticipos definida por Contabilidad. IT-07 verifica la póliza y la devolución antes de Gate 1. No diferir D7 para este flujo».

### ALG-03 · ALTA · Algoritmos

- **Qué está mal:** D-2 requiere extender el hold hasta `expires_at` del QR más margen, pero el diagrama renueva el hold antes de solicitar el intent y antes de que Pey devuelva la vigencia del QR. No se declara si el plazo máximo de Pey se conoce de antemano ni cómo se maneja un QR con vigencia distinta.

- **Escenario de falla:** Se renueva por un plazo estimado; Pey devuelve un QR que vence más tarde. El hold expira antes del pago y otro paciente ocupa el horario. El paciente original paga y termina en `SLOT_LOST`.

- **Evidencia:** plan §3 (orden `renewHold` antes de `request.resolved`) y §7, D-2; `OnlineBookingService.java:97-103` calcula la vigencia del hold con minutos locales.

- **Cambio propuesto al plan (texto exacto: sección, tabla, fila):** §3, reemplazar el paso `renewHold`: «Configurar y verificar con Pey una vigencia máxima de QR; renovar el hold hasta ese máximo más margen antes de emitir; no exponer el QR hasta confirmar la renovación. Si no se puede conocer o renovar la vigencia, no emitir y registrar el fallo de forma idempotente».

### DEP-02 · ALTA · Dependencias y calendario

- **Qué está mal:** IT-11, descrito como despliegue y cobro real, está en Fase 1 antes de B14, B10, B11, B12, A4 y A5. Así el piloto puede procesar dinero sin los casos duros, ticket/asiento, conciliación y booking idempotente.

- **Escenario de falla:** En el cobro real de prueba llega un pago duplicado, tardío o válido cuyo hold ya no está disponible. El dinero se acredita, pero todavía no están desplegados los consumidores que deben registrar ticket, abrir y tramitar el caso o reservar la cita.

- **Evidencia:** plan §8: IT-11 en Fase 1; B14/B10/B11/B12/A5/A4 en Fase 2. El requisito de autorización separada para el cobro no resuelve la falta de esas dependencias.

- **Cambio propuesto al plan (texto exacto: sección, tabla, fila):** §8, fila IT11, “Depende de”: «B6, B9, B10, B11, B12, A4, A5, K8 y M-casos». Añadir a notas: «Antes de completar estas dependencias, solo pruebas simuladas; cualquier smoke test real usa cuenta de prueba autorizada y conciliación manual aprobada, sin tráfico de pacientes».

### SEG-01 · ALTA · Seguridad

- **Qué está mal:** La elegibilidad requiere monto y estado, pero el plan no especifica una vinculación obligatoria del webhook con `pey_charge_id`, la cuenta Pey de la clínica y la moneda. El parser actual no extrae cuenta/merchant ni moneda.

- **Escenario de falla:** Un webhook firmado por Pey para otra transacción o cuenta llega con el mismo monto y un estado elegible. Si el consumidor correlaciona solo por monto o referencia incompleta, puede marcar pagado el intent equivocado o de otra clínica.

- **Evidencia:** `PeyWebhookFields.java:7-12`; `payment_intents` guarda `clinic_id` y `pey_charge_id` en `V20261209_2100__payments_intents_and_fraud_reviews.sql:13-29`; `StandardWebhookSignature.java:52-80` valida firma, pero no la asociación de negocio.

- **Cambio propuesto al plan (texto exacto: sección, tabla, fila):** §9, fila “Manipulación de monto”: «Además del monto, validar coincidencia exacta de `chargeId` con el intent, estado final liquidado, `currency=MXN` y cuenta/beneficiario Pey asociado a `clinic_id`. Si el webhook no trae un dato firmado, consultarlo a Pey con la credencial de esa clínica; no confirmar solo por monto».

### ALG-04 · ALTA · Algoritmos y mensajería

- **Qué está mal:** El plan asume entrega al menos una vez y ordenada, pero el relay marca publicado tras `convertAndSend` sin esperar confirmación ni retorno de mensaje no enrutable. Además, `SKIP LOCKED` permite que otro nodo tome una secuencia posterior; el relay publica a RabbitMQ dentro de la transacción que mantiene bloqueadas las filas.

- **Escenario de falla:** Una clave de ruteo no tiene cola enlazada; RabbitMQ descarta el mensaje, `convertAndSend` no informa un error al caller y el relay borra el outbox. Se pierde `payment.codi.confirmed`. Con dos relays, una fila bloqueada también permite que se publique una posterior antes de la anterior.

- **Evidencia:** `OutboxRelay.java:31-52`; `JdbcOutboxStore.java:23-29,51-58`; `RabbitOutboxEventSender.java:29-32`; `OutboxRelayScheduler.java:21-23`.

- **Cambio propuesto al plan (texto exacto: sección, tabla, fila):** §2, I5/I6, añadir: «El relay solo elimina una fila tras publisher confirm y sin retorno de mensaje no enrutable. La reclamación usa lease para no mantener transacción/bloqueos de PostgreSQL durante la llamada a RabbitMQ. Definir orden por agregado y soportar eventos fuera de orden en consumidores; IT-12 prueba dos relays y pérdida de confirmación».

### CUM-01 · ALTA · Cumplimiento

- **Qué está mal:** §10 atribuye obligaciones Fintech y secundarias a “Pey” por ser proveedor de pagos, sin identificar la entidad legal, autorización ni flujo de fondos. Tampoco basta con que Clinerya diga que no custodia fondos: se debe verificar quién contrata, cobra y recibe cada pago y si hay intermediación.

- **Escenario de falla:** Pey es solo una pasarela, o el flujo real cambia quién recibe o controla fondos. Las tareas de continuidad, incidentes, nube, devoluciones y cumplimiento se asignan a la entidad equivocada y Gate 1 se aprueba sin revisar la función real de Clinerya o la clínica.

- **Evidencia:** afirmaciones del plan §2 I7 y §10; su alcance jurídico no se verifica con el código del repositorio.

- **Cambio propuesto al plan (texto exacto: sección, tabla, fila):** §8, fila IT11, “Depende de”: «Dictamen legal/compliance de roles y flujo de fondos por entidad, cuenta beneficiaria, contratación, CoDi/SPEI y alcance Fintech antes de cobro real». §10, párrafo Fintech: «No asignar obligaciones a Pey ni a Clinerya hasta confirmar entidad legal, autorización y función contractual con fuentes oficiales vigentes».

### SEG-02 · ALTA · Seguridad

- **Qué está mal:** I9 y §9 dicen que el publicador no registra payloads, pero el sender los registra en `DEBUG`. El evento de pago incluye `patientId`; además, la bandeja conserva `raw_body` en texto y el plan no fija su retención, acceso o supresión.

- **Escenario de falla:** Con logging `DEBUG`, un evento de pago queda en logs junto al identificador del paciente. Si el cuerpo del webhook contiene datos adicionales, queda guardado en la bandeja y sus respaldos sin plazo de borrado definido.

- **Evidencia:** `RabbitOutboxEventSender.java:17-32`; `PaymentRegisteredEvent.java:15-26`; `V20261209_2200__payments_pey_webhook_inbox.sql:9-21`; `JdbcPeyWebhookInbox.java:23-28,55-66`.

- **Cambio propuesto al plan (texto exacto: sección, tabla, fila):** §9, fila “PII en logs/eventos”: «No serializar ni registrar payloads a ningún nivel. Minimizar `patientId` en eventos; clasificar HMAC e IDs correlacionables como datos seudonimizados. M3 define cifrado, acceso auditado y retención/borrado de `raw_body`, incluidos respaldos; IT-08 prueba logs DEBUG y purga».

### EST-01 · MEDIA · Máquina de estados

- **Qué está mal:** La tabla permite `ISSUING→UNKNOWN` para timeout o error ambiguo, pero no define `ISSUING→ISSUE_FAILED` para una respuesta de Pey que confirme inequívocamente que no creó el cobro.

- **Escenario de falla:** Pey responde rechazo definitivo de cuenta o de parámetros. El intent queda en `ISSUING` o se clasifica como `UNKNOWN`; la conciliación consulta una operación inexistente y no hay regla explícita para terminarla.

- **Evidencia:** plan §4; `ck_payment_intents_status` permite `ISSUE_FAILED` pero no prescribe la transición desde `ISSUING`: `V20261209_2100__payments_intents_and_fraud_reviews.sql:36-40`.

- **Cambio propuesto al plan (texto exacto: sección, tabla, fila):** §4, añadir fila: «`ISSUING→ISSUE_FAILED`: rechazo Pey definitivo que garantiza que no creó cobro; guardar código normalizado. Timeout, desconexión o respuesta ambigua siguen a `UNKNOWN` y no se reemiten hasta conciliar».

### ALG-05 · MEDIA · Algoritmos

- **Qué está mal:** I11 requiere UTC y `TIMESTAMPTZ`, pero la vigencia de los holds se guarda como `timestamp` sin zona y se representa con `LocalDateTime`. No se define la conversión entre la expiración del intent y la del hold.

- **Escenario de falla:** Payments calcula el vencimiento del QR como instante UTC y Agenda lo compara como hora local sin zona. Un cambio de zona de la JVM o una configuración distinta entre servicios mueve la expiración efectiva y puede liberar el hold antes del pago.

- **Evidencia:** `V59__online_booking_holds_and_settings.sql:10-20`; `SlotHold.java:11-20`; `JdbcSlotHoldRepository.java:39-42`.

- **Cambio propuesto al plan (texto exacto: sección, tabla, fila):** §2, I11: «Vigencias y pagos usan `Instant`/`TIMESTAMPTZ`, con conversión UTC explícita en JDBC. Los horarios de cita son tiempo civil de clínica y conservan `ZoneId`; no se comparan como expiraciones UTC».

### SEG-03 · MEDIA · Seguridad

- **Qué está mal:** La llave de HMAC del paciente no tiene versión ni procedimiento de rotación compatible con las señales antifraude. La rotación de llave Pey sí aparece en el plan.

- **Escenario de falla:** Al rotar la llave HMAC, el mismo paciente produce un hash nuevo. Las consultas antifraude por `patient_hmac` dejan de contar sus intents previos dentro de 24 horas y se reinicia su historial.

- **Evidencia:** el contrato especifica HMAC en `docs/contracts/antifraud/README.md:7-13`; el índice usa el hash en `V20261209_2100__payments_intents_and_fraud_reviews.sql:61-65`, sin versión de llave.

- **Cambio propuesto al plan (texto exacto: sección, tabla, fila):** §9, fila “Fuga de llave de Pey”: «Definir rotación independiente de la llave HMAC con versión, doble lectura/cómputo durante la ventana antifraude y retiro de la llave anterior tras vencer esa ventana; probar que los conteos no se reinician».

### DEP-03 · MEDIA · Dependencias y calendario

- **Qué está mal:** El plan se refiere a reglas “1.3”, “1.6”, “1.7” y a “1.1–1.8”, pero §1 contiene criterios numerados del 1 al 7, no esas reglas. No es posible comprobar autorizaciones, reglas de migración ni dependencias contra referencias ausentes.

- **Escenario de falla:** Un implementador interpreta “autorización 1.3” o “regla 1.7” de forma distinta y publica una migración o cobro real sin la autorización o validación que esperaba el plan.

- **Evidencia:** plan §1, §2 I10, §5 y §8; las referencias no tienen una definición correspondiente en §1.

- **Cambio propuesto al plan (texto exacto: sección, tabla, fila):** §1, antes de los criterios: «Agregar la lista numerada 1.1–1.8 con su texto, alcance y responsable; o reemplazar cada referencia por sección/documento y versión exactos». Revisar las referencias de §2, §5 y §8 después de incorporarla.

### CUM-02 · MEDIA · Cumplimiento

- **Qué está mal:** El mapa ISO mezcla formato de datos, controles técnicos y obligaciones de gestión. ISO 4217 no define el almacenamiento en centavos; ISO 8601 no convierte por sí mismo los tiempos locales en UTC; ISO 20022 no debe atribuirse al flujo CoDi/Pey sin confirmar el contrato aplicable. El mapa tampoco distingue requisitos normativos de guías o controles voluntarios.

- **Escenario de falla:** El equipo declara “cumplimiento ISO” por tener centavos, fechas UTC y un contrato Pey, pero no tiene un sistema de gestión, análisis de aplicabilidad ni la semántica de mensajes exigida por el esquema que realmente usa.

- **Evidencia:** plan §10, mapa ISO; afirmaciones de aplicabilidad requieren confirmar edición, alcance contractual y fuentes oficiales vigentes.

- **Cambio propuesto al plan (texto exacto: sección, tabla, fila):** §10, título de la tabla: «Mapa orientativo de controles, no declaración de certificación». Filas ISO 4217/8601/20022: «Separar código de moneda, formato de fecha, zona horaria y modelo de mensajes; citar la especificación oficial aplicable al flujo». Filas ISO 27001/27002/27701/27035/22301/31000: «Indicar alcance, edición y si aplica por ley, contrato, certificación o recomendación; asociar evidencias concretas de B3, B7, B10, B11, B12 e IT-08/12».

## 3. Respuestas a las preguntas de la sección 13

1. **Concurrencia y transiciones:** Sí. Faltan la expiración contra `paidAt` cuando el worker va retrasado, la carrera renovación/liberación del hold, el replay de `request.resolved` tras un fallo y el retry de Agenda tras un commit parcial. Un CAS basta para serializar una transición de una fila si se condiciona por estado, se comprueba el número de filas y todos los efectos de base de datos/outbox confirman en la misma transacción. No basta para una llamada HTTP ni para una operación Agenda ya confirmada fuera de esa transacción. Fijar un orden global de bloqueos y mantener corto el bloqueo por médico.

2. **`UNKNOWN`:** Sí conviene mantenerlo explícito. Diferencia “emisión en curso” de “resultado ambiguo que requiere conciliación” y bloquea la reemisión ciega. Debe poder salir a `ISSUED` o `ISSUE_FAILED` solo con consulta concluyente a Pey. Si Pey no permite consultar por una referencia estable, el caso debe ir a revisión manual, no a reintento automático.

3. **Idempotencia Pey/Cash/Accounting:** `intentId` sirve si Pey garantiza idempotencia para esa cuenta, ese endpoint y durante toda la ventana de conciliación; hay que verificar la retención de la llave y su respuesta ante la misma solicitud. Sin esa garantía, timeout equivale a `UNKNOWN`, consulta por referencia comercial y no reemisión hasta descartar el cobro. UUIDv5 más `source_event_id UNIQUE` y `source_ref` puede deduplicar un solo ticket/evento si el ID se mantiene estable. No registra por sí solo una segunda transacción liquidada ni deduplica los casos si M-casos no agrega unicidad.

4. **Seguridad:** Además de los hallazgos SEG-01/02/03, fijar límite de frecuencia en el borde, validación del estado final liquidado, correlación charge/cuenta/moneda, reglas de acceso y bitácora para cada transición de casos, y esquema/retención del cuerpo crudo. El contrato antifraude debe tratar `patientHmac` como dato seudonimizado y restringir acceso, no como dato anónimo.

5. **Mapa normativo/ISO:** No declararía aplicabilidad u obligación de Pey, Clinerya, clínicas ni OpenRouter sin dictamen por entidad y flujo. Separar obligaciones legales/regulatorias, contractuales y controles recomendados; no asignar numerales sin validar las ediciones y fuentes oficiales. El mapa de ISO requiere las correcciones indicadas en CUM-02.

6. **Fases y reglas 1.1–1.8:** Sí: mover `M-unknown` y el índice de intent vivo antes de B6; impedir cobros reales a pacientes hasta tener B14, Cash/Accounting, conciliación y booking idempotente. Las reglas 1.1–1.8 no están definidas en §1, por lo que sus dependencias no se pueden validar todavía.

## 4. Lo que NO pude verificar offline

- **NO VERIFICABLE OFFLINE:** vigencia, alcance y modificaciones de las circulares de Banxico citadas, el supuesto límite de 6,000 UDIs, su conversión efectiva a pesos y si aplica igual a solicitud push, QR y mensaje CoDi. Legal/compliance debe confirmarlo en DOF, fuentes oficiales de Banxico y especificación de Pey.
- **NO VERIFICABLE OFFLINE:** vigencia máxima del mensaje/QR y el significado de “pago final” en el API de Pey; soporte, alcance y ventana temporal de idempotency keys; campos firmados de moneda, beneficiario, `paidAt`, cancelación y devolución. Confirmar en contrato y documentación de Pey.
- **NO VERIFICABLE OFFLINE:** entidad legal y autorización de Pey; función de cada parte como comercio, intermediario, proveedor o beneficiario; obligaciones aplicables de Ley Fintech, regulación secundaria y continuidad/incidentes/nube. Confirmar con legal/compliance usando contratos, flujo de fondos y fuentes vigentes de DOF/CNBV/Banxico.
- **NO VERIFICABLE OFFLINE:** texto vigente, entrada en vigor y alcance de la LFPDPPP citada; clasificación legal de `patientId`, `patientHmac`, transacciones y citas; aviso, tratamiento de datos sensibles, encargados, transferencias, retención y supresión. Confirmar en DOF y con legal/compliance, incluyendo el flujo hacia antifraude y OpenRouter.
- **NO VERIFICABLE OFFLINE:** tratamiento CFDI del anticipo, momento de emisión, aplicación/cancelación y registro contable; plazo de conservación de registros. Confirmar con fiscal/contable contra reglas SAT vigentes y política de la clínica.
- **NO VERIFICABLE OFFLINE:** aplicabilidad de LFPIORPI, umbrales y sujetos obligados para cada entidad y flujo. Confirmar con legal/compliance; no inferirlo solo del monto del anticipo.
- **NO VERIFICABLE OFFLINE:** alcance PCI DSS del flujo real con Pey y si alguna pantalla, integración o dato procesa tarjeta. Confirmar mediante inventario del flujo y el adquirente/proveedor.
- **NO VERIFICABLE OFFLINE:** edición vigente, alcance y obligaciones contractuales de las normas ISO listadas. Compliance debe confirmar fuentes oficiales, alcance/certificación y si cada control es requisito o recomendación.

## 5. Veredicto

VEREDICTO: DESACUERDO (18 hallazgos abiertos: DEP-01, CON-01, CON-02, ALG-01, IDE-01, IDE-02, ALG-02, ALG-03, DEP-02, SEG-01, ALG-04, CUM-01, SEG-02, EST-01, ALG-05, SEG-03, DEP-03, CUM-02)