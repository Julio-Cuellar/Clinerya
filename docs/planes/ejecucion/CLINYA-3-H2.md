# CLINYA-3 H2 — Estados del anticipo y cotización porcentual

## Hallazgos y mapa de transiciones

La política se consulta en Automation al resolver la solicitud, no cuando Payments recibe el evento: `AppointmentRequestService.accept` (`clinerya-automation-domain/.../AppointmentRequestService.java:232-263`) y `choose` (`:155-190`) llaman a `depositFor` (`:409-414`). Si la decisión trae importe positivo, Automation renueva el hold, hace CAS al estado `AWAITING_PAYMENT` y publica `PAYMENT_REQUIRED` (`:165-179`, `:235-249`, `:422-426`). En caso contrario agenda y queda en `BOOKED`. La regla de reprogramación sin anticipo ocurre antes de consultar la política (`:409-414`).

| Estado de origen | Evento/acción | Destino | Evidencia y condición |
|---|---|---|---|
| `PENDING` | médico acepta; política no exige pago | `BOOKED` | `AppointmentRequestService.java:251-263`; agenda antes del CAS y evento `BOOKED` |
| `PENDING` | médico acepta; importe > 0 | `AWAITING_PAYMENT` | `AppointmentRequestService.java:235-249`; hold renovado a ventana de pago y evento `PAYMENT_REQUIRED` |
| `PENDING` | médico rechaza / propone / vence la solicitud | `REJECTED` / `OPTIONS_PROPOSED` / `EXPIRED` | `AppointmentRequestService.java:266-304,344-351` |
| `OPTIONS_PROPOSED` | paciente elige; política no exige pago | `BOOKED` | `AppointmentRequestService.java:155-190` |
| `OPTIONS_PROPOSED` | paciente elige; importe > 0 | `AWAITING_PAYMENT` | `AppointmentRequestService.java:165-179`; renueva el hold elegido, libera las otras opciones, publica `PAYMENT_REQUIRED` |
| `OPTIONS_PROPOSED` | paciente declina / vence | `DECLINED` / `EXPIRED` | `AppointmentRequestService.java:193-201,344-351` |
| `AWAITING_PAYMENT` | `issued` / `suspended` correlacionado | `AWAITING_PAYMENT` | `PaymentEventService.java:372-380`; adopta `intentId` e intento |
| `AWAITING_PAYMENT` | fallo seguro correlacionado | `PAYMENT_FAILED` | `PaymentEventService.java:164-178,383-389`; libera hold y avisa al paciente |
| `AWAITING_PAYMENT` | pago confirmado y agenda acepta | `BOOKED` | `PaymentEventService.java:218-259` |
| `AWAITING_PAYMENT` | pago confirmado y agenda rechaza | `PAYMENT_BOOKING_FAILED` | `PaymentEventService.java:242-280`; evento de caso y aviso al paciente |
| `AWAITING_PAYMENT` | caduca hold sin evento adoptado | `EXPIRED` | `AppointmentRequestService.java:325-360`; barrido CAS, libera hold y publica vencimiento |
| `PAYMENT_FAILED` | paciente reintenta | `AWAITING_PAYMENT` | `PaymentEventService.java:293-321`; importe guardado se conserva, nuevo hold, intento creciente |
| `PAYMENT_FAILED` | llega confirmación tardía del intento vigente | `BOOKED` / `PAYMENT_BOOKING_FAILED` | `PaymentEventService.java:218-280`; re-aparta el horario antes de intentar agendar |
| `BOOKED`, `REJECTED`, `DECLINED`, `EXPIRED`, `PAYMENT_BOOKING_FAILED` | evento pago repetido o no correlacionado | sin cambio | consumidores validan estado/correlación; `PaymentEventService.java:221-230,262-269,372-380` |

En `AppointmentRequest.java:115-221` agregué guardas en las transiciones de agenda y pago para rechazar fuentes inválidas. Se mantienen permitidas las confirmaciones tardías desde `PAYMENT_FAILED`, que ya forman parte del comportamiento existente.

## Política, cálculo y carreras

- **FIXED y PERCENT ya cotizan en Payments.** `DepositPolicyService.quoteDeposit` usa centavos; `FIXED` queda limitado al total del servicio (`DepositPolicyService.java:50-71,94-99`). `PERCENT` multiplica puntos base y redondea mitad hacia arriba al centavo usando enteros (`:101-106`). La política valida porcentajes hasta 10 000 bp (100 %) en `DepositPolicy.java:39-47`; la cita gratis/resultado redondeado a cero no exige anticipo. El límite CoDi rechaza montos mayores, incluidos porcentajes; el valor igual al máximo se acepta (pruebas existentes `DepositPolicyServiceTest`).
- **Base real:** el adaptador `QuotedDepositDecisionAdapter` obtiene el `serviceId` de la solicitud y el precio fijo vigente del catálogo de tratamientos; convierte pesos a centavos half-up (`clinerya-automation-infra/.../QuotedDepositDecisionAdapter.java:66-84`). Precio ausente, variable, no encontrado o sin `serviceId` devuelve `NONE`; no inventa precio. Hoy ese camino no avisa a la clínica.
- **Snapshot actual:** `awaitingPayment` guarda `depositCents` y `validUntil` en la solicitud (`AppointmentRequest.java:144-154`), y el importe se publica en `AppointmentRequestResolvedEvent` (`AppointmentRequestService.java:422-426`). La cola lleva `depositCents` y no precio, modo ni valor de política (`RequestResolvedMessage.java:13-31`). Por ello, desactivar/cambiar el porcentaje después del evento no recalcula el importe ya elegido. Sin embargo, Payments vuelve a leer política para cuenta/presencia y TTL (`CodiIssuanceService.java:221-242`): política ausente provoca fallo; una política desactivada que siga persistida no bloquea el cobro, pero puede cambiar el TTL usado. El importe que usa el intento viene del evento, no de una recotización.
- **Cuenta Pey inactiva:** la cotización convierte la falta de cuenta en `NOT_CONFIGURED`; el adaptador avisa a la clínica y devuelve `NONE`, así que actualmente la solicitud se agenda sin anticipo (`QuotedDepositDecisionAdapter.java:58-63,86-105`). **Emisión deshabilitada:** `RequestResolvedListener` solo se crea si `app.payments.codi.issuance-enabled` está activo (`application.yml:78`; listener: `RequestResolvedListener.java:32-40`). Si está apagado, el evento queda acumulado en Rabbit y no se crea intento; Automation no queda colgado indefinidamente porque el barrido vence el hold tras `validUntil` y publica `EXPIRED` (`AppointmentRequestService.java:325-360`), que notifica al paciente (`AgentRequestOutcomeService.java:65-69`). No hay aviso específico de emisión deshabilitada a la clínica/paciente mientras corre la ventana.
- **Mensaje al paciente:** `PAYMENT_REQUIRED` informa el importe y plazo implícito, pero no el porcentaje (`AgentRequestOutcomeService.java:71-78`). El contrato y solicitud no conservan el porcentaje aplicado.
- **Auditoría pendiente:** actualmente la solicitud guarda solo `deposit_cents`; el intent guarda el importe, no el modo, valor de política ni base. Para cumplir la auditoría solicitada hay que extender `appointment_requests`, `payment_intents`, los mapeos/constructores y el contrato aditivo del evento/cola. Esto requiere migración nueva y fue dejado como decisión explícita del supervisor; no se añadió columna en este frente.

## Cambio realizado por archivo

- `clinerya-automation/clinerya-automation-domain/.../AppointmentRequest.java`: valida estados fuente para `booked`, `awaitingPayment`, `paymentEventApplied`, `paymentFailed`, `paymentRetry`, `bookedByPayment` y `paymentBookingFailed`; impide transiciones ilegales y exige intento de reintento monotónico.
- `clinerya-automation/clinerya-automation-domain/src/test/.../AppointmentRequestPaymentTest.java`: añade pruebas de transiciones inválidas y booking desde estados válidos.
- `clinerya-automation/clinerya-automation-domain/src/test/.../PaymentEventConsumersTest.java`: ajusta el setup de intento 3 para representar un fallo previo y un reintento válido, según la máquina de estados.
- `clinerya-frontend/src/modules/payments/logic/depositPolicy.ts`: añade `percentExample`, que muestra base de referencia de $800 y usa half-up entero.
- `clinerya-frontend/src/modules/payments/logic/depositPolicy.test.ts`: prueba ejemplo, redondeo y entrada inválida.
- `clinerya-frontend/src/modules/payments/components/DepositPolicyForm.tsx`: aclara que PERCENT se aplica al precio fijo del servicio del catálogo; muestra el ejemplo con el porcentaje escrito y half-up. En FIXED presenta el monto configurado.
- `docs/planes/ejecucion/CLINYA-3-H2.md`: este mapa, análisis y pendientes.

## Pruebas

- **ROJO observado:** `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-automation/clinerya-automation-domain -am -Djacoco.skip=true -Dtest=AppointmentRequestPaymentTest -Dsurefire.failIfNoSpecifiedTests=false` — 9 pruebas; 2 fallaron por las transiciones ilegales que el modelo aceptaba.
- **VERDE focal:** `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-automation/clinerya-automation-domain -am -Djacoco.skip=true -Dtest=AppointmentRequestPaymentTest,AppointmentRequestPaymentFlowTest -Dsurefire.failIfNoSpecifiedTests=false` — 32 pruebas, 0 fallos.
- **Payments:** `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-payments/clinerya-payments-domain -am -Djacoco.skip=true` — 428 pruebas, 0 fallos. Incluye cotización PERCENT, half-up, 100 %, cero redondeado, FIXED, límites, cuenta faltante y emisión/idempotencia a nivel de dominio.
- **Automation completo:** `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-automation/clinerya-automation-domain -am -Djacoco.skip=true` — 513 pruebas, 0 fallos; incluye reintento, booking fallido, expiración e idempotencia.
- **Arquitectura requerida:** `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-app -am -Djacoco.skip=true -Dtest='*ArchTest,DomainEventTopologyTest' -Dsurefire.failIfNoSpecifiedTests=false` — 15 pruebas, 0 fallos.
- **Frontend no ejecutado:** `npm test -- --run src/modules/payments/logic/depositPolicy.test.ts` no pudo iniciar: `npm: command not found`; tampoco están `node`, `pnpm` o `node_modules/.bin/vitest`. No se descargaron herramientas ni dependencias.
- No se creó base temporal ni se ejecutaron migraciones/scripts de esquema; no hubo cambios de esquema. No se tocaron servicios externos ni el stack.

## Pedidos a otros frentes / decisiones del supervisor

1. **Decisión recomendada (sin cuenta Pey o servicio sin precio):** si la política está activa y no se puede cotizar/cobrar, fallar cerrado: no agendar automáticamente sin anticipo; soltar/expirar el hold, avisar al paciente para buscar alternativa y avisar a la clínica con motivo sin PII. Hoy la falta de cuenta agenda sin anticipo (con aviso clínico); precio ausente agenda sin anticipo y sin aviso. Confirmar si se migra a la opción recomendada o se acepta el comportamiento actual.
2. **Emisión deshabilitada:** el supervisor debe decidir si activar siempre el listener en producción o añadir readiness/bloqueo que impida activar anticipos cuando no se emite; hoy vence automáticamente el hold, pero no hay aviso temprano específico a la clínica.
3. **Auditoría durable:** aprobar columnas para `appointment_requests` y `payment_intents` (modo, valor de política, base del servicio y monto en centavos) y migración posterior a `V20261215_1300`. También acordar contrato aditivo opcional de `request.resolved` para `serviceTotalCents`, `depositMode`, valor aplicado; ignorar nulos en eventos antiguos.
4. **Coordinación payments/Automation:** extender el resultado de cotización de core y el adaptador `QuotedDepositDecisionAdapter` para propagar el snapshot anterior. El DTO de cola de Payments ya ignora campos JSON desconocidos, por lo que admite el despliegue aditivo, pero hay que probar mensajes encolados antiguos y nuevos.
5. **Mensaje del paciente:** para informar porcentaje junto al monto, extender `AppointmentRequestResolvedEvent` y persistencia de solicitud con porcentaje/base aplicada; hoy solo puede mostrarse el monto final.
6. Ejecutar las pruebas frontend cuando exista Node/Vitest en el entorno offline.

## Mensaje de commit propuesto

`CLINYA-3 H2: validar transiciones del anticipo y explicar PERCENT`

RED/GREEN: pruebas de dominio primero mostraron 2 fallos en transiciones desde estados inválidos; guardas y setup de reintento llevaron Automation (513), Payments (428) y arquitectura/eventos (15) a verde. Pendiente: frontend no ejecutado por ausencia de Node/npm; snapshot auditable, aviso de precio ausente y manejo preventivo de emisión deshabilitada requieren decisión/superficie de esquema y coordinación indicada arriba.
