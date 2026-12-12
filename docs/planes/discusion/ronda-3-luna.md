# Discusión ronda 3 (Luna 6)

Revisé los informes en el orden pedido y contrasté el código contra `origin/integraciones-y-pruebas`. Solo lectura; no ejecuté pruebas.

## A. Estado

| id | estado | razón / texto que lo cierra |
|---|---|---|
| IDE-02 | RESUELTO | Gate-P exige una disposición aprobada y probada para cada transacción liquidada; el caso no sustituye la conciliación (§8, plan:203). |
| ALG-04 | PARCIAL | B15 ya exige confirm correlacionado y detección de returns, pero el plan no fija un timeout máximo ni el tamaño efectivo del lote (§6 E14 y §8 B15, plan:146, 180). Ver N-12. |
| ALG-05 | PARCIAL | I11 contempla conversión y prueba de cambio horario, con migración condicional. Falta que la prueba cubra explícitamente el retroceso de hora y sea requisito antes de Gate 1. Ver B. |
| N-01 | RESUELTO | §6.1 fija el orden y separa las llamadas a Agenda y Pey de las transacciones de Payments (plan:150-155). |
| N-02 | RESUELTO | B9 usa las columnas de `payment_intents` en Gate 1 y M-casos se crea antes de B14 (plan:124, 185-187). La recuperación de transacciones del inbox queda como hueco distinto, N-11. |
| N-03 | ABIERTO | El índice evita un reintento mientras no haya resultado concluyente, pero falta el camino manual para `EXPIRED`/`CANCELLED` si Pey no ofrece `getCharge`; además, cerrar un caso no demuestra que el QR antiguo ya no pueda cobrarse (§4, plan:90-105, 244). Texto de cierre en B. |
| N-04 | RESUELTO | Gate-P ahora exige disposición contable para primarias, duplicadas y tardías, incluida conciliación manual documentada (§8, plan:203). Q-L7 sigue siendo una dependencia de Contabilidad. |
| N-05 | PARCIAL | La entrega con ACK/return está cubierta, pero la espera no tiene límite operativo explícito (§8 B15, plan:180). Ver N-12. |
| N-06 | RESUELTO | IT11 exige entorno y colas aislados, identidad sintética, conciliación y que los mensajes no se reproduzcan contra datos reales (plan:186). |
| N-07 | RESUELTO | La gracia es configurable y B12 consulta `getCharge` antes de cerrar un vencido ambiguo; la autoridad temporal es `paidAt` (§4, plan:102). |
| N-08 | RESUELTO | El ledger conserva hechos append-only y `payment_refunds` lleva el historial separado (plan:124). Ver N-14 para los campos mínimos del registro de devolución. |
| N-09 | RESUELTO | Las dependencias de A5, B10, B12, B14 e IT-12 están incorporadas (§6 y §8, plan:148, 187-193). |

## B. Puntos no aceptados tal cual

1. **ALG-05 — la razón basta solo con una prueba DST concreta y bloqueante.** Hay un caso de falla: en una zona que atrasa el reloj de 02:00 a 01:00, un hold creado a la primera ocurrencia de 01:55 con TTL de 10 minutos calcula `expiresAt=02:05` mediante aritmética de `LocalDateTime`. Diez minutos reales después son las 01:05 de la segunda ocurrencia; `expiresAt.isAfter(now)` sigue siendo verdadero y el hold puede bloquear el horario cerca de una hora adicional. La columna `timestamp` no guarda cuál ocurrencia de 01:00–01:59 corresponde. Esto encaja con el cálculo local de TTL (`OnlineBookingService.java:97-103`), la comparación civil (`SlotHold.java:31-33`) y la persistencia sin zona (`V59__online_booking_holds_and_settings.sql:14-20`; `JdbcSlotHoldRepository.java:39-42,66-76`). I11 reconoce el riesgo, pero no detalla la prueba (§2, plan:53).

   **Texto exacto para cerrar:** «Antes de Gate 1, IT-12 prueba la expiración en una zona con retroceso DST: crea un hold a las 01:55 de la primera ocurrencia, TTL 10 min, y verifica que a los 10 minutos reales ya no esté activo. También ejecuta la comparación con zonas de JVM distintas. Si falla cualquiera de esas aserciones, migrar `expires_at` a `TIMESTAMPTZ` antes de Gate 1».

2. **N-03 — `CLOSED` es una buena protección contra cobros paralelos, pero las salidas no están completas.** Con Q-P1 sin `getCharge`, un intent `EXPIRED` o `CANCELLED` queda en el índice vivo: §4 solo permite llevarlos a `CLOSED` tras una consulta concluyente de que no hubo pago y que el QR ya no admite pagos. No hay transición de esos estados a revisión manual. A la inversa, `REVIEW_REQUIRED→CLOSED` libera el índice por “caso resuelto” sin exigir esa misma prueba (§4, plan:103-104, 244). Así, puede bloquear reintentos legítimos indefinidamente o habilitarlos mientras el QR anterior aún acepta pagos.

   **Texto exacto para cerrar:** «Si `getCharge` no está disponible, `EXPIRED`/`CANCELLED` pueden pasar a `REVIEW_REQUIRED` para conciliación manual, pero ningún cierre libera el índice vivo hasta documentar que el intento no liquidó y que el QR ya no es cobrable. Resolver el caso comercial sin esa evidencia no basta para `CLOSED`; mientras falte, no se permite reintento automático».

3. **M-agenda retirada — la atomicidad es viable, pero el patrón existente no prueba el caso RabbitMQ.** `TransactionalAppointmentRequestUseCase` envuelve las operaciones de respuesta del médico en una TX; no es el listener de confirmación de pago (`TransactionalAppointmentRequestUseCase.java:23-24,39-60`). `SlotBookingAdapter` dice que depende de una transacción exterior (`SlotBookingAdapter.java:15-18`), y `OnlineBookingService` consume el hold antes de crear la cita (`OnlineBookingService.java:114-135`). Para un evento Rabbit, el listener existente delega a un `RequestOutcomeProcessor` transaccional, pero procesa otro evento y no tiene inbox visible (`AppointmentRequestResolvedListener.java:17-21`; `RequestOutcomeProcessor.java:22-25`). La factory de listeners configura retry/DLQ, no una transacción compartida de base y broker (`RabbitListenerRetryConfig.java:56-67`).

   Por tanto, si A5 no tiene un handler transaccional propio que cubra Agenda, solicitud y outbox, un error tras consumir el hold pero antes del CAS `BOOKED` deja el hold consumido y la solicitud pendiente. Si el inbox se confirma en una TX separada antes de la operación, el replay puede descartarse aunque la reserva haya fallado. El ACK Rabbit no forma parte de la TX SQL; un replay después del commit debe ser inocuo.

   **Conclusión:** retirar M-agenda conserva la garantía **solo** si se cumple N-10.

## C. Huecos nuevos

**§6.1, orden de bloqueos:** no veo un ciclo nuevo si se implementa exactamente como está escrito. `bookHeldSlot` lee el hold antes del advisory lock y vuelve a leerlo después; esa primera lectura no toma un bloqueo de fila (`OnlineBookingService.java:119-124`). En el camino actual `accept`, la solicitud se lee antes, pero se actualiza después de reservar y esa lectura no es `FOR UPDATE` (`AppointmentRequestService.java:152-162`). El nuevo código sí debe tomar el bloqueo de agenda, releer el hold `FOR UPDATE` y aplicar CAS como exige §6.1. La liberación actual aún no sigue ese patrón (`OnlineBookingService.java:107-110`); E13 ya ordena corregirlo.

### N-10 · ALTA · Atomicidad e idempotencia RabbitMQ

- **Qué está mal:** E8 dice “TX única”, pero A5 no especifica el límite del handler Rabbit ni que el inbox forme parte de esa TX. I6 sí exige inbox/idempotencia (§2 y §6 E8, plan:48, 140).
- **Escenario:** llega `payment.codi.confirmed`; el listener confirma el inbox por separado o `bookHeldSlot` confirma antes que el CAS de la solicitud. Luego falla la escritura `BOOKED`. El replay se descarta por inbox, o ve el hold `CONSUMED` y termina en `SLOT_LOST`.
- **Evidencia:** A5 se describe como consumidor (§8, plan:193), pero el wrapper transaccional existente es para aceptar/rechazar/proponer opciones (`TransactionalAppointmentRequestUseCase.java:23-24,39-60`). El adaptador de Agenda presupone una TX exterior (`SlotBookingAdapter.java:15-18`).
- **Cambio propuesto (texto exacto):** «El listener RabbitMQ de `payment.codi.confirmed` solo delega a un handler `@Transactional`. Una única TX local inserta el inbox con `eventId` único, consume el hold y crea la cita, aplica CAS de la solicitud a `BOOKED` y escribe el outbox. Inbox, Agenda, solicitud y outbox usan el mismo DataSource y transaction manager; el ACK Rabbit ocurre después del commit. Un replay posterior al commit es no-op por inbox; un fallo previo al commit revierte todos los cambios. IT-12 prueba fallo entre `book` y `BOOKED`, y commit seguido de fallo antes del ACK».

### N-11 · MEDIA · Backfill y conciliación

- **Qué está mal:** el backfill de M-casos parte de `payment_intents`, pero esa fila contiene un solo `pey_transaction_id` por intent. El inbox conserva los eventos y transacciones recibidos (§5 y §8, plan:124, 185-187).
- **Escenario:** durante el smoke aislado de Gate 1 llegan dos transacciones distintas para el mismo charge. B9 conserva la primaria en M2; la secundaria queda en M3, pues B14 aún no está desplegado. Backfillear solo intents pierde la secundaria del ledger. Si el backfill y el replay posterior intentan insertar la misma transacción, el índice único evita duplicar filas, pero sin manejo explícito del conflicto puede abortar o descartar una fila sin validar que sus datos coincidan.
- **Evidencia:** M2 tiene un único campo `pey_transaction_id` (`V20261209_2100__payments_intents_and_fraud_reviews.sql:25-29`); el inbox guarda cada `transaction_id` (`V20261209_2200__payments_pey_webhook_inbox.sql:9-27`); B9 no escribe ledger en Gate 1 (plan:185).
- **Cambio propuesto (texto exacto):** «Antes de Gate-P, M-casos hace backfill idempotente de las transacciones primarias desde M2 y reprocesa desde M3 todas las transacciones recibidas antes de B14, incluidas las de Gate 1. `transaction_id` único deduplica; todo conflicto compara los campos inmutables y falla explícitamente si difieren. Gate-P verifica que inbox, ledger y conciliación externa coincidan y no haya filas pendientes».

### N-12 · ALTA · Disponibilidad y bloqueo del outbox

- **Qué está mal:** B15 requiere confirm síncrono pero no fija timeout ni lote máximo (§8, plan:180). El scheduler actual mantiene una TX durante todo el relay, con lote predeterminado de 100 (`OutboxRelayScheduler.java:15-23`); el claim bloquea las filas con `FOR UPDATE SKIP LOCKED` (`JdbcOutboxStore.java:23-30`).
- **Escenario:** RabbitMQ tarda o no responde a confirms. Si cada `send` espera secuencialmente, una TX puede retener filas y conexión durante toda la espera de cada mensaje; con el lote predeterminado, los eventos `confirmed` se acumulan y las operaciones de pagos/citas quedan pendientes.
- **Evidencia:** el relay espera que `send` regrese antes de borrar cada fila (`OutboxRelay.java:43-52`); el plan solo dice “lote pequeño” y prueba timeout, no configura su límite (plan:146, 148, 180).
- **Cambio propuesto (texto exacto):** «Para el MVP de relay único, configurar `batch-size=1` y timeout de publisher confirm correlacionado de 3 s. Timeout, nack o return lanza excepción; el relay marca fallo y termina el ciclo, liberando la fila al cerrar la TX. IT-12 comprueba que el timeout no borra el outbox. No aumentar el lote ni desplegar un segundo relay sin medir el límite total de espera y revisar el uso de lease».

### N-13 · MEDIA · Privacidad y contrato del webhook

- **Qué está mal:** la opción B16 de no persistir `raw_body` es razonable, pero “campos normalizados + hash” no enumera los campos necesarios para procesar y conciliar (§8, plan:196). El parser actual solo extrae tipo, transacción, charge y monto (`PeyWebhookFields.java:4-12`); el servicio guarda el resto del cuerpo para procesamiento posterior (`PeyWebhookService.java:54-67`).
- **Escenario:** se elige la opción sin cuerpo, pero B8/B9 necesitan `paidAt`, estado final, moneda o cuenta firmada para validar la liquidación (§4, plan:101-102). Si esos valores no quedan normalizados, no se puede confirmar con seguridad ni reconstruir el evento tras el ACK.
- **Evidencia:** M3 tiene columnas normalizadas limitadas y `raw_body NOT NULL` (`V20261209_2200__payments_pey_webhook_inbox.sql:9-27`); el plan requiere correlación de cuenta, moneda, estado y `paidAt` (§3-4, plan:79, 101-102).
- **Cambio propuesto (texto exacto):** «Si B16 elige no persistir el cuerpo, verificar la firma sobre los bytes recibidos y persistir todos los campos firmados que usan B8/B9/B14: webhook y transacción, charge, estado final, monto, moneda, cuenta/beneficiario, `paidAt`, timestamp firmado, resultado de validación y hash. Ampliar M3 y procesar desde esos campos normalizados. Un evento firmado que no se pueda parsear queda en revisión y nunca confirma automáticamente».

### N-14 · MEDIA · Conciliación de devoluciones

- **Qué está mal:** sacar `refund_status` del ledger mantiene inmutable el hecho de liquidación, pero `payment_refunds` solo se especifica como tabla de historial enlazada por `transaction_id`; no define monto ni identificador idempotente de cada devolución (plan:124).
- **Escenario:** una devolución parcial se registra y luego se reintenta manualmente. Sin monto y referencia únicos no se distingue una segunda devolución de una repetición ni se valida que la suma devuelta no supere la liquidación.
- **Evidencia:** Gate-P exige disposición contable para cada transacción y B10 debe probar la póliza y devolución (plan:188, 203).
- **Cambio propuesto (texto exacto):** «Cada devolución registra `refund_id`/llave idempotente única, `transaction_id`, monto en centavos, moneda, fecha, referencia o comprobante externo, actor y resultado. El historial de estados no modifica el hecho de liquidación; la conciliación verifica que las devoluciones acumuladas no excedan el cobro».

## D. Optimización final

1. Mantener retirada M-agenda si se incorpora N-10: se evita la migración de `appointment_id` y la atomicidad se conserva en una TX local.
2. Mantener B9 sin ledger en Gate 1 y M-casos antes de B14/Gate 2; procesar y validar el inbox histórico antes de Gate-P.
3. Hacer el único cobro real en IT11 y usar WireMock para el spike de B3; se valida Pey con menos costo y sin smoke redundante.
4. Elegir la opción B16 sin cuerpo bruto si Legal la acepta; guardar todos los campos normalizados necesarios y hash conserva validación y conciliación con menor exposición y retención.
5. Mantener relay único y diferir lease/multinstancia; lote uno y timeout acotado limitan cuánto se retienen filas SQL.
6. Conservar el piloto asistido y diferir A6/A7/A8, PDF/correo y observabilidad avanzada si el alcance lo permite; se mantiene el camino de cobro seguro sin completar autoservicio.
7. No migrar `expires_at` de entrada: correr la prueba DST exacta antes de Gate 1 y migrar solo si falla; se evita una migración innecesaria sin desplegar la ambigüedad.
8. Mantener liquidaciones y devoluciones separadas: el ledger queda append-only y los movimientos de devolución son conciliables sin sobrescribir settlements.

## E. Acuerdos y desacuerdos

**Acuerdos:** quedan cerrados IDE-02 y N-01, N-02, N-04, N-06, N-07, N-08 y N-09. La estrategia de `CLOSED` con índice vivo es correcta como protección contra reintentos ciegos; la separación de liquidación y devolución también.

**Desacuerdos pendientes:** N-03 no tiene un camino de cierre manual seguro ante falta de `getCharge`, ni condiciona todo `CLOSED` a que el QR antiguo no sea cobrable. M-agenda sigue condicionada a que A5 ejecute inbox, Agenda, solicitud y outbox en una sola TX desde el handler Rabbit. ALG-05 necesita la prueba de retroceso DST antes de Gate 1. N-05/ALG-04 sigue sin límites concretos de timeout/lote. El backfill de Gate 1 no menciona las transacciones secundarias guardadas en M3.

## F. No verificable offline

- No está disponible aquí la respuesta de Pey a Q-P1 sobre consulta concluyente, caducidad/cancelación y si un QR puede seguir cobrándose después del vencimiento.
- No se verificaron las zonas horarias efectivas de las clínicas; eso determina si el escenario de retroceso DST aplica a alguna agenda.
- No hay datos de ejecución de Gate 1 para comparar inbox, ledger y conciliación.

## G. Veredicto

VEREDICTO: DESACUERDO (3 abiertos: N-03, N-10, N-12)