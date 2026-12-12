# Discusión ronda 2 (Luna 6)

Todas las citas de código corresponden a `origin/integraciones-y-pruebas`. La revisión fue de solo lectura; no ejecuté pruebas ni consulté la red.

## A. Estado de los 18 hallazgos

| id | estado | razón / texto que lo cierra |
|---|---|---|
| DEP-01 | RESUELTO | M-unknown queda antes de B6 y aparece como dependencia de B6 (§5 y §8; plan:112-120, 167-175). |
| CON-01 | RESUELTO | E13 y A1 exigen el mismo bloqueo y CAS para las mutaciones del hold (§6 y §8; plan:143, 168). |
| CON-02 | RESUELTO | E8 y A5 fijan una TX para booking, `BOOKED` y outbox, además del id de cita en M-agenda (§5, §6 y §8; plan:119, 138, 184). |
| ALG-01 | RESUELTO | La elegibilidad usa `paidAt`, no la hora de recepción, y se contempla `EXPIRED→RISK_PENDING` (§4 y §6; plan:101-110, 133). La gracia sin una base operacional queda como tema nuevo en N-07. |
| IDE-01 | RESUELTO | `source_event_id` único recupera el intent ante replay; un reintento legítimo llega como comando nuevo (§4-6; plan:94, 118, 135). |
| IDE-02 | PARCIAL | M-casos agrega ledger y unicidad del caso, pero el tratamiento contable de pagos duplicados y tardíos aún depende de Q-L7. **Texto exacto:** «Antes de Gate-P, cada transacción liquidada se incluye una sola vez en conciliación y recibe una disposición contable aprobada: ingreso, cuenta transitoria o proceso manual documentado con Accounting. Un caso de revisión no sustituye esa conciliación». |
| ALG-02 | RESUELTO | B10 emitirá `fullyPaid=false` para el anticipo, que el código contable acredita a anticipos (plan:160; código: `JournalEntryService.java:147-155`). |
| ALG-03 | RESUELTO | B3 debe confirmar la vigencia máxima con Pey; B6 renueva antes de mostrar el QR y vuelve a comprobar la vigencia real (§3 y §7; plan:70-75, 153). |
| DEP-02 | RESUELTO | La exposición a pacientes se mueve a Gate-P. Gate 1 queda limitado a smoke controlado, sin pacientes y con conciliación manual (§7-8; plan:161, 177, 190-194). Falta acotar el aislamiento operativo; ver N-06. |
| SEG-01 | RESUELTO | Se exige correlación de `chargeId`, cuenta, MXN, monto y estado liquidado, con consulta a Pey cuando falte un dato firmado (§4 y §9; plan:100-102, 207). |
| ALG-04 | PARCIAL | Acepto diferir el lease si se garantiza un relay único, pero B15 no dice cómo `send` espera y reporta el confirm y el return. **Texto exacto:** «`send` solo retorna después del confirm correlacionado y de verificar que no hubo return; nack, return o timeout lanza excepción. El relay marca fallo y detiene el lote. El despliegue limita el relay a una instancia; se habilita lease antes de desplegar más». |
| CUM-01 | RESUELTO | I7 ya declara la hipótesis sin atribuir obligaciones antes del dictamen; Gate-P exige resolver roles y flujo de fondos (§2 y §10; plan:49, 223-238, 194). |
| SEG-02 | RESUELTO | I9 prohíbe PII en logs/eventos y B16 incluye retención, cifrado y purga de bandeja y respaldos antes de Gate-P (§2, §8-9; plan:51, 187, 215, 194). |
| EST-01 | RESUELTO | §4 distingue rechazo definitivo `ISSUING→ISSUE_FAILED` de resultado ambiguo `ISSUING→UNKNOWN` (plan:97-100). |
| ALG-05 | PARCIAL | I11 separa hora civil de cita y UTC de Payments, pero deja también `expires_at` del hold como hora civil sin zona. **Texto exacto:** «`start_at` y `end_at` de Agenda son hora civil con `ZoneId`; `slot_holds.expires_at` es un instante (`Instant`/`TIMESTAMPTZ`) y se compara en UTC. La conversión de zona se aplica solo a los horarios de cita». |
| SEG-03 | RESUELTO | Se incorpora `patient_hmac_kid` y se define doble cómputo durante la ventana antifraude (§5 y §9; plan:118, 210). |
| DEP-03 | RESUELTO | §1.1 ahora incluye las reglas 1.1–1.8 que faltaban (§1; plan:17-28). |
| CUM-02 | RESUELTO | §10 presenta el mapa como orientativo, separa formatos de cumplimiento y deja naturaleza/ediciones por confirmar (§10.3; plan:240-249). |

## B. Mis posiciones parciales

- **IDE-02 — me convence que no se cree un ticket ni un asiento de ingreso para el duplicado antes de que Contabilidad decida su disposición.** Evita reconocerlo como ingreso sin criterio aprobado. No me convence dejarlo solo en el ledger y el caso al llegar a Gate-P: en ese momento cada cobro recibido debe aparecer en conciliación y tener una disposición contable. El texto de cierre está en A; la brecha actual se detalla en N-04.

- **DEP-02 — me convence la separación Gate 1/Gate-P.** Un smoke con cuenta de prueba del equipo, monto acotado y conciliación manual responde a la dependencia de Pey sin exponer pacientes. A Gate-P deben llegar los consumidores, la conciliación y los casos ya integrados. Para evitar que un evento de smoke quede en una cola compartida, hay que añadir el límite operativo de N-06.

- **ALG-04 — me convence diferir el lease por agregado mientras haya exactamente un relay desplegado.** El lease no es requisito inmediato si el relay confirma cada envío, rechaza returns y los consumidores toleran eventos fuera de orden. Sí debe aplicarse antes de escalar a varias instancias; B15 necesita además el contrato de confirmación descrito en A y N-05.

## C. Huecos nuevos

### N-01 · ALTA · Transacciones y concurrencia

- **Qué está mal:** B6 llama a `renewHold` en Agenda, pero no se define si B6 mantiene abierta una transacción ni el orden global entre la fila de `payment_intents`, el advisory lock por médico y la fila del hold. E13 exige bloqueo y CAS, pero no fija el orden.
- **Escenario de falla:** B6 bloquea primero el intent y luego espera el advisory lock; A5 mantiene el advisory lock y, si valida o bloquea el mismo intent, espera esa fila. PostgreSQL detecta el ciclo y aborta una operación. También puede haber ciclo entre renovador y `bookHeldSlot` si uno toma primero la fila del hold y el otro primero el advisory lock.
- **Evidencia:** El plan pone el CAS a `ISSUING` antes de `renewHold` y luego una llamada a Pey, pero no delimita transacciones (§3; plan:70-75). Hoy Agenda envuelve cada operación en `@Transactional` (`TransactionalOnlineBookingUseCase.java:41-56`); `bookHeldSlot` toma el advisory lock antes de guardar el hold (`OnlineBookingService.java:118-134`). El adaptador actual llama al servicio de dominio dentro de la transacción exterior (`SlotBookingAdapter.java:14-18`), y Automation documenta que agenda, solicitud y outbox comparten una transacción (`TransactionalAppointmentRequestUseCase.java:16-18,39-43`).
- **Cambio propuesto (texto exacto):** «B6 confirma `ISSUING` en una TX corta y la cierra antes de llamar Agenda. `renewHold` ejecuta una TX corta en Agenda. Todo mutador del hold sigue este orden: leer `doctorStaffId` sin bloqueo, tomar advisory lock por clínica/médico, leer la fila `FOR UPDATE`, y aplicar CAS desde `ACTIVE`. No se mantiene bloqueada una fila de Payments durante la llamada a Agenda o a Pey. A5 no bloquea el intent mientras sostiene el advisory lock de Agenda».

### N-02 · ALTA · Dependencias de migración

- **Qué está mal:** B9 declara que escribirá el ledger primario en Fase 1, pero `payment_transactions` se crea en M-casos, asignada a Fase 2.
- **Escenario de falla:** Llega el smoke de Gate 1; B9 intenta insertar la liquidación en una tabla que aún no existe y aborta la transacción, o no puede cumplir su nota de aceptación.
- **Evidencia:** M-casos crea `payment_transactions` en Fase 2 (§5 y §8; plan:122, 176, 178). B9 y Gate 1 están en Fase 1 (plan:176-177). La tabla M2 existente ya guarda `pey_transaction_id`, `paid_amount_cents` y `paid_at` (`V20261209_2100__payments_intents_and_fraud_reviews.sql:25-29`).
- **Cambio propuesto (texto exacto):** «Para Gate 1, B9 persiste el cobro primario en los campos ya existentes de `payment_intents`; no escribe `payment_transactions`. M-casos crea el ledger antes de B14/Gate 2 y backfilla los intents liquidados que deban conservarse. Si B9 debe escribir el ledger desde Fase 1, adelantar su migración antes de B9».

### N-03 · ALTA · Idempotencia de reintentos

- **Qué está mal:** El índice vivo incluye `PAID`, pero excluye `EXPIRED`, `CANCELLED` y `REVIEW_REQUIRED`. El estado local `EXPIRED` no demuestra por sí mismo que Pey cerró el QR ni que no hubo pago.
- **Escenario de falla:** Se marca `EXPIRED` por el reloj local y se crea un intent nuevo. El QR anterior todavía permite pagar, o un pago anterior llega tarde; el paciente acaba con dos transacciones para una solicitud. Un `REVIEW_REQUIRED` tras pago también podría dejar paso a otro intent.
- **Evidencia:** La lista del índice parcial excluye esos estados (§5; plan:118); el job expira por `expires_at + 120 s` y ausencia momentánea de webhook `RECEIVED` (§4; plan:102). B3 contempla consultar `getCharge`, pero §4 lo exige explícitamente para resolver `UNKNOWN`, no como condición de reintento (`plan:100`).
- **Cambio propuesto (texto exacto):** «Solo se crea un nuevo intent después de `ISSUE_FAILED` con rechazo definitivo sin cargo, o después de que `getCharge` confirme que el intento anterior no pagó y que el QR ya no admite pago. `EXPIRED`, `CANCELLED` y `REVIEW_REQUIRED` bloquean nuevos intents mientras el resultado financiero no sea concluyente. Cada comando de reintento tiene un `source_event_id` estable y único».

### N-04 · ALTA · Conciliación con Cash/Accounting

- **Qué está mal:** El ledger registra pagos duplicados/tardíos, pero el flujo del plan lleva a Cash/Accounting solo el `payment.codi.confirmed` primario. No se especifica una disposición contable o una conciliación para las demás transacciones.
- **Escenario de falla:** Pey deposita dos transacciones; la primaria genera ticket y asiento, la segunda solo queda en Payments. El estado bancario queda por encima del libro contable sin una tarea de conciliación ni un registro de cuenta transitoria.
- **Evidencia:** La secuencia conecta `confirmed` con Cash, pero el ledger de duplicados/casos vive en Payments (§3-5; plan:82-85, 108, 122). El flujo actual de Cash exige usuario autorizado y caja abierta para `registerTicket` (`TicketService.java:63-79`); genera un `PaymentRegisteredEvent` con ID aleatorio (`TicketService.java:184-196`). Accounting deduplica por `source_event_id`, pero procesa ese evento de ticket (`JournalEntryService.java:120-123,157-170`).
- **Cambio propuesto (texto exacto):** «Antes de Gate-P, Contabilidad define y prueba cómo aparece cada transacción liquidada una sola vez: ticket/asiento si corresponde, cuenta transitoria o conciliación manual documentada. La transacción primaria sigue el puerto de Cash y `payment.registered`; duplicados y tardíos se concilian desde el ledger mediante una salida o procedimiento explícito. Un caso de revisión no sustituye ese registro».

### N-05 · ALTA · Outbox/RabbitMQ

- **Qué está mal:** B15 pide confirms y returns, pero no define que el sender espere el resultado correlacionado antes de regresar. El relay marca publicado en cuanto `send` retorna.
- **Escenario de falla:** Si el sender solo configura callbacks asíncronos, `send` vuelve antes del nack o del return; el relay borra la fila del outbox y se pierde la señal `confirmed`.
- **Evidencia:** El relay llama a `send`, captura solo excepciones sincrónicas y luego marca publicado (`OutboxRelay.java:43-52`). Esa marca borra la fila (`JdbcOutboxStore.java:50-58`). El sender actual llama `convertAndSend` sin esperar confirmación (`RabbitOutboxEventSender.java:29-32`), dentro del método `@Transactional` del scheduler (`OutboxRelayScheduler.java:18-23`).
- **Cambio propuesto (texto exacto):** «B15 correlaciona cada publicación con su publisher confirm y ReturnCallback. `send` solo retorna tras ACK y sin return; nack, return o timeout lanza excepción. El relay conserva `markFailed` y `break`. Para el MVP, limitar el lote a una cantidad pequeña y mantener una sola instancia del relay; el confirm debe tener timeout acotado. IT-12 cubre routing sin cola enlazada, nack, timeout y ACK seguido de rollback de la transacción».

### N-06 · MEDIA · Gate 1 y aislamiento del smoke

- **Qué está mal:** Gate 1 puede publicar `payment.codi.confirmed` antes de que estén B10, A4 y A5. No se especifica si el broker y las colas del smoke están aislados del entorno de integración posterior.
- **Escenario de falla:** El smoke cobra y publica `confirmed`; el evento queda en una cola duradera compartida sin consumidor o se procesa cuando se despliega B10, generando después un ticket de una prueba que ya se había conciliado manualmente.
- **Evidencia:** Gate 1 depende de B6, B9, K4 y B15; B10, A4 y A5 quedan en Fase 2 (§8; plan:177-184). La ruta `confirmed` hacia Agenda y Cash está en §3 (plan:82-85).
- **Cambio propuesto (texto exacto):** «Gate 1 corre en un entorno o tenant de prueba con rutas y colas aisladas de Gate-P; cada smoke usa identidad sintética y un cobro autorizado del equipo, se concilia y revierte según el procedimiento aprobado, y sus mensajes no se reproducen contra datos reales. Si no se puede aislar el broker, desplegar antes los consumidores idempotentes y registrar el smoke como transacción de prueba».

### N-07 · MEDIA · Expiración y gracia

- **Qué está mal:** La gracia fija de 120 s no está vinculada a una ventana de entrega confirmada por Pey ni a la tolerancia de reloj. La ausencia de una fila `RECEIVED` solo describe lo visible en la base cuando corre el job.
- **Escenario de falla:** El job revisa el intent al vencer la gracia mientras el webhook aún está en tránsito; expira y libera el hold. Después llega el webhook con `paidAt ≤ expires_at`; el plan lo recupera a `RISK_PENDING`, pero el horario puede haberse ocupado y se convierte en `SLOT_LOST`.
- **Evidencia:** Expiración, fila `RECEIVED` y gracia están en §4 y E3 (§6; plan:102-103, 133). La salida a revisión si el hold ya no está disponible está prevista en plan:103.
- **Cambio propuesto (texto exacto):** «La gracia es configurable y se fija con la ventana de entrega y el desfase de reloj confirmados con Pey. Antes de cerrar un intent vencido ambiguo, B12 consulta `getCharge` cuando esté disponible. La elegibilidad sigue dependiendo exclusivamente de `paidAt`; si el pago fue oportuno pero el hold ya se perdió, se conserva el ledger y se abre `SLOT_LOST` con disposición de devolución definida».

### N-08 · MEDIA · Ledger y devoluciones

- **Qué está mal:** M-casos llama inmutable al ledger y al mismo tiempo incluye `refund_status`, que cambiaría durante la devolución.
- **Escenario de falla:** La clínica tramita una devolución y actualiza esa columna, sobrescribiendo el estado anterior; si no la actualiza para respetar la inmutabilidad, el ledger no refleja la devolución.
- **Evidencia:** Definición de `payment_transactions` y campos de devolución en §5, y flujo manual en §7 (plan:122, 157).
- **Cambio propuesto (texto exacto):** «`payment_transactions` conserva hechos de liquidación append-only. El estado de devolución vive en el caso o en una tabla de devoluciones con historial de cambios, enlazada por `transaction_id`; no se actualiza el hecho original de liquidación».

### N-09 · MEDIA · Dependencias y verificación

- **Qué está mal:** Algunas dependencias de §8 no reflejan el contrato que consume la tarea: A5 y B10 reciben el evento producido por B9, y B12 depende de la bandeja y la consulta de Pey. IT-12 no enumera E6, aunque la repetición de `completed` es parte de la matriz.
- **Escenario de falla:** A5 o B10 se integra contra un esquema de evento todavía cambiante; B12 queda sin la consulta/bandeja necesaria para distinguir webhooks pendientes; la ruta `completed` duplicada no se ejercita en IT-12.
- **Evidencia:** Dependencias de A5/B10/B12 (§8; plan:179-184), `getCharge` en B3 (§8; plan:173) y E6/IT-12 (§6; plan:136, 146).
- **Cambio propuesto (texto exacto):** «A5 y B10 dependen del contrato de B9; A5 también de A4. B12 declara dependencias de B3 y B8. B14 declara B8 si procesa resultados de la bandeja. IT-12 incluye E6 y las fallas de confirmación/return de E14».

**M-agenda e idempotencia:** No veo necesario mantener M-agenda si A5 realmente comparte una transacción local con Agenda, Automation y outbox. El código ya usa ese patrón: `TransactionalAppointmentRequestUseCase` envuelve la operación y el adaptador entra al servicio de Agenda dentro de esa transacción (`TransactionalAppointmentRequestUseCase.java:16-18,39-43`; `SlotBookingAdapter.java:14-18,48-50`). Con CAS/inbox y outbox atómicos, un replay no deja una cita creada con solicitud pendiente. Si A5 cruza un límite de proceso o base de datos, sí se necesita recuperación durable por hold.

## D. Optimización

### D1 clasificación

| elemento | Gate 1 | Gate-P | diferible | justificación |
|---|---:|---:|---:|---|
| M-unknown, B2/B3/B5/B6/B8, K1-K5, A1/M5, B15 | Sí | Sí | No | Son la emisión segura, antifraude, recepción de webhook y mensajería confiable del smoke. B3 debe validar campos y vigencia de Pey; el único cobro real sería IT11. |
| A1: CAS y bloqueo común de holds | Sí | Sí | No | Sin hold renovable no se conserva el horario del QR. Mantener TTL máximo verificable y evitar upserts que revivan holds. |
| M-agenda `appointment_id` | No | No* | Sí* | *Diferible si A5 usa la misma TX local que Agenda, Automation y outbox; conserva idempotencia mediante CAS/inbox y rollback atómico. |
| B9 para smoke | Sí | Sí | No | En Gate 1 basta persistir el settlement primario en M2; no exige aún el ledger completo de conflictos. |
| `payment_transactions` y M-casos/B14 | No | Sí | Hasta Gate 2 | Necesarios para duplicados, tardíos y casos antes de abrir a pacientes. La tabla debe estar antes de B14, no antes del smoke si B9 usa M2. |
| B10/M4 y camino Cash→Accounting | No | Sí | Hasta Gate 2 | Debe existir antes de cobrar a pacientes; Gate 1 puede conciliar manualmente en aislamiento. |
| B11/B12 | No | Sí | Hasta Gate 2 | Casos, devoluciones, expiración y conciliación operacional son condiciones de paciente real. |
| A4/A5 | No | Sí | Hasta Gate 2 | La confirmación debe reservar la cita una sola vez y tolerar replay antes de Gate-P. |
| K6-K8, DLQ, alertas y métricas mínimas | No | Sí | Hasta Gate 2 | Se puede diferir despliegue de observabilidad avanzada; no el manejo de fallos, replay y alertas operativas. |
| B16 para `raw_body` | Datos sintéticos y purga | Sí | Full encryption solo si se elimina el body antes de persistir | Para Gate-P hay que resolver retención/acceso; opción más simple: validar firma, guardar campos mínimos y no persistir el body. |
| IT-01/02/04/05/06/09 | Sí | Sí | No para sus componentes | Contratos, bandeja, idempotencia, antifraude y migraciones se verifican antes de activar el flujo correspondiente. |
| IT-07/08/10/12 | No | Sí | Hasta Gate 2/Gate 3 | Cadena contable, privacidad, E2E y concurrencia deben pasar antes de Gate-P; IT10/12 pueden preceder Gate-P como Gate 3. |
| IT11 smoke controlado | Sí | No | No | Un único smoke de proveedor; no equivale a autorización de pacientes. |
| Q-L1–Q-L9, Q-P1, decisión contable y autorización de despliegue | No | Sí | No | Son condiciones de Gate-P; su respuesta no se puede sustituir por código. |
| A3/A6 | No | Sí si el canal de pacientes es chatbot | Sí para piloto asistido | A3 calcula anticipo; A6 controla estado/reintento. Se puede diferir autoservicio si la primera cohorte opera con apoyo manual y el alcance lo dice. |
| A7/A8, PDF/correo, Prometheus/Alertmanager | No | No* | Sí* | *Si el piloto funciona con mensajes básicos, alertas in-app y soporte manual. OpenRouter también añade un tercero y no es condición del cobro seguro. |
| Lease por agregado y relay multi-instancia | No | No* | Sí* | *Con una sola instancia del relay aplicada como límite operativo; implementar antes de escalar instancias. |
| Reclasificación del anticipo al prestar el servicio (D7) | No | No* | Sí* | *Puede seguir fuera del MVP si Contabilidad aprueba el anticipo como pasivo y define conciliación/manual para el momento del servicio. |

### D2 simplificaciones

1. **Retirar M-agenda del MVP bajo la garantía transaccional local.** Una migración menos; A5 puede tomar el patrón existente de Automation, con Agenda, request y outbox en una TX (`TransactionalAppointmentRequestUseCase.java:16-18,39-43`). La garantía se conserva solo si `eventId`/llave de negocio, CAS, creación de cita y outbox comparten esa transacción. Si el servicio deja de compartir base, este recorte deja de ser válido.

2. **No crear el ledger antes del smoke.** `payment_intents` ya tiene id, transacción Pey, monto liquidado y `paid_at` (`V20261209_2100__payments_intents_and_fraud_reviews.sql:25-29`). Úsalo para Gate 1; crea el ledger completo antes de Gate 2/B14. Esto corrige la dependencia de N-02 sin mover M-casos a Fase 0.

3. **Reutilizar mecanismos, no tablas ajenas.** `source_event_id UNIQUE` de Accounting sirve para deduplicar el asiento. El patrón `INSERT ... ON CONFLICT DO NOTHING` con resultado de filas afectadas de `stripe_applied_invoices` puede inspirar la idempotencia del puerto Cash (`JdbcAppliedInvoiceRepository.java:15-19`). No reutilizaría esa tabla, que es propiedad de Billing y de facturas Stripe.

4. **Mantener separados hechos y casos.** No fusionaría ledger y casos en una tabla: una liquidación es un hecho financiero; un caso es un flujo mutable de investigación/devolución. Sí sacaría `refund_status` del ledger append-only y dejaría la devolución en el caso o en una tabla de movimientos.

5. **Simplificar B16 si no hay obligación de retener el cuerpo.** El esquema actual guarda `raw_body TEXT NOT NULL` (`V20261209_2200__payments_pey_webhook_inbox.sql:9-21`). Después de verificar firma y extraer campos mínimos, persistiría los campos normalizados y, si sirve para diagnóstico, un hash del cuerpo; eliminaría el body bruto. Esto evita cifrado y purga complejos de respaldos, sujeto a la decisión de Legal sobre evidencia y retención.

6. **Evitar dos cobros de prueba.** B3 menciona un cobro real de un centavo y Gate 1 también es smoke real. Hacer el spike de B3 con documentación y WireMock; reservar un único cobro controlado para IT11.

### D3 ruta crítica y carga

La ruta principal es: contrato/credenciales de Pey y K0 → M-unknown/A1/B5/B8 → B6 → B9 → B14/Cash/A4/A5 → Gate 2 → IT10/IT12 → dictamen y Gate-P. La fecha de Gate-P depende del dictamen legal y contable; no hay una fecha comprometida (§8; plan:196-197).

La carga está concentrada:

- **Líder, Fase 0:** M-unknown, A1, B5, B8 y B15; luego B9, integración, B11 y autorizaciones. La ventana de dos o tres días no es creíble sin estimación por tarea.
- **Dev-Payments:** B2/B3/B6 en Fase 1; B14/B12/A3/A5 en Fase 2; luego IT10/IT12. Es la ruta crítica de implementación y no tiene holgura para cambios de contrato de Pey.
- **Dev-Antifraude/Cash:** K1-K5 y luego B10/K6-K8. B10 puede desarrollarse en paralelo a B14 contra el contrato de B9, pero no cerrar integración antes de B9/M4.
- **Todos:** Gate 3 concentra E2E, concurrencia y rotación en dos días.

Se puede acortar sin recortar seguridad: un solo smoke real, retiro de M-agenda si A5 usa la TX existente, B15 en paralelo a Payments con revisión del Líder, y trabajo paralelo de Cash y Automation contra el contrato congelado de B9. Añadir las dependencias de N-09 y un estimado de persona-días por tarea antes de comprometer fechas. El supuesto de llave Pey disponible el 14 es un riesgo de calendario, no una dependencia bajo control del equipo.

### D4 algoritmos

- **`UNKNOWN`:** conservarlo. Es correcto no reemitir en timeout; la recuperación automática depende de que `getCharge` dé resultado concluyente. Si Pey no permite búsqueda estable, dejarlo en revisión manual. Usar `source_event_id` como llave del evento/comando que creó cada intent.
- **Gracia de expiración:** no usar 120 s como autoridad. La autoridad temporal es `paidAt`; la gracia solo es un margen operacional. Configurarla con datos confirmados de entrega y desfase, y consultar `getCharge` antes de cerrar casos ambiguos.
- **Hold:** renovar una vez antes de emitir hasta `qr_ttl` máximo confirmado por Pey más margen. No retener la fila del intent durante esa llamada ni durante HTTP a Pey. Una segunda renovación al recibir webhook agrega una llamada y otro punto de contención; puede eliminarse si el hold inicial cubre el TTL/margen. Si un pago llega más tarde y el horario ya se ocupó, conservar el cobro en ledger y abrir `SLOT_LOST` con devolución definida.
- **Ledger:** `transaction_id UNIQUE`, hechos de settlement inmutables, un evento de salida determinista por transacción y conciliación de duplicados/tardíos antes de Gate-P. El ticket primario conserva `source_ref` de intent y `payment.registered` su ID determinista para Accounting.
- **Relay:** mantener confirmación síncrona correlacionada para el MVP de una instancia; lote pequeño para limitar el tiempo con locks de PostgreSQL. El `break` del relay sigue siendo adecuado si nack/return/timeout se convierten en excepción sincrónica.

## E. Acuerdos y desacuerdos

**Cerrado:** M-unknown antes de B6; CAS común para holds; `paidAt` en vez de orden de worker; `source_event_id` para replay; anticipo con `fullyPaid=false`; correlación de webhook con charge/cuenta/moneda; Gate-P separado para pacientes; y los cambios de lenguaje normativo y versionado HMAC.

**Aún discuto:** disposición contable y conciliación de duplicados/tardíos; límite transaccional y orden de locks de `renewHold`; reintento después de `EXPIRED`/`REVIEW_REQUIRED`; migración del ledger respecto a B9; contrato síncrono de B15; aislamiento del smoke; validez de los 120 s; y `expires_at` de hold como instante UTC. También quitaría M-agenda si A5 garantiza una TX local.

## F. No verificable offline

- **NO VERIFICABLE OFFLINE:** entidad legal, autorización y rol contractual de Pey; quién recibe y controla fondos y obligaciones por entidad. Confirmar con Legal/Compliance usando contrato y flujo real, más fuentes oficiales vigentes.
- **NO VERIFICABLE OFFLINE:** vigencia, alcance y límite de las circulares/reglas CoDi/SPEI citadas, incluido límite y conversión; confirmar con Legal/Compliance y Pey en DOF/Banxico/CNBV.
- **NO VERIFICABLE OFFLINE:** vigencia QR, campos realmente firmados (`paidAt`, cuenta, moneda), idempotency key, ventana, búsqueda y resultado final de `getCharge`; confirmar con Pey.
- **NO VERIFICABLE OFFLINE:** clasificación, aviso, encargados, transferencias y retención/supresión de `raw_body`, ledger y respaldos bajo la ley vigente; confirmar con Legal/Privacidad.
- **NO VERIFICABLE OFFLINE:** tratamiento de anticipo, CFDI, devoluciones, duplicados/tardíos, cuenta transitoria y reclasificación tras prestar el servicio; confirmar con Fiscal/Contabilidad.
- **NO VERIFICABLE OFFLINE:** aplicabilidad de LFPIORPI/PLD y PCI DSS por entidad y flujo; confirmar con Legal/Compliance, Seguridad y Pey.
- **NO VERIFICABLE OFFLINE:** edición, alcance y naturaleza contractual o voluntaria de normas ISO listadas; confirmar con Compliance.
- **NO VERIFICABLE OFFLINE:** autorización contractual de Pey para Gate 1 con una cuenta de equipo y el procedimiento de reverso; confirmar con Pey y el responsable financiero.

## G. Veredicto

VEREDICTO: DESACUERDO (12 abiertos: IDE-02, ALG-04, ALG-05, N-01, N-02, N-03, N-04, N-05, N-06, N-07, N-08, N-09)