# Informe de ejecución — CLINYA-2 B15 (agente Claude C3), rama `CLINYA-2-b15-messaging`

Alcance: fila B15 de §8, I5, E14, §9 (pérdida de eventos), IT-12/IT-12a en la parte sin broker. Documento de la regla 1.5:
`docs/planes/ejecucion/b15-clinerya-messaging.md`.

## 1. Tareas completadas y commits

| Parte | Commit | Contenido |
|---|---|---|
| B15 (1/2) | `d6d0127` | sender con confirm correlacionado, returns, timeout 3 s; relay (dead tras N, continuar, break solo global); scheduler `batch-size=1` en bucle con tope 20; sin payload a ningún nivel; `attempts` en `OutboxEvent` |
| B15 (2/2) | `0d6c7ee` | inventario de routing keys, `domain.unconsumed`, DLQ de eventos nuevos, `EventQueues`/`TopologyVerifier`, monitor de profundidad y alertas, `ConfirmedDeadLetterRecoverer`, IT con broker (condicionada), prueba de topología en `clinerya-app` |
| Documentos | (este commit) | `b15-clinerya-messaging.md` e informe |

El esquema del outbox (V56) ya admite `dead_at` y `attempts`: no se creó la migración `V20261212_1300__messaging_outbox_dead.sql`.

## 2. Pruebas

Comando: `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-messaging -am`

- Línea base (antes de tocar nada): 18 pruebas en messaging, 0 fallos.
- RED parte 1 (compilación de pruebas, la implementación no existía):
  `cannot find symbol: class OutboxBrokerUnavailableException`, `class OutboxDeliveryException`,
  `package com.jclinical.messaging.alerts does not exist`, `class MessagingAlerts`.
- GREEN parte 1: 47 pruebas, 0 fallos. Un test previo cambió de forma intencional (`publishesPayloadToDomainExchangeAndRoutingKey` y
  `exhaustedMessage…` usan ahora el `send` de 4 argumentos con `CorrelationData`; sin confirm el sender espera el timeout).
- RED parte 2: `cannot find symbol` en `ConfirmedDeadLetterRecoverer`, `DomainEventsTopologyConfig`, `EventQueues`, `TopologyVerifier`, `DomainEventRoutingInventory`.
  Un fallo de lógica intermedio: el recoverer conservaba el prefijo `error.` por defecto (clave `error.billing.invoice.paid`); se movió `setErrorRoutingKeyPrefix("")` al constructor.
- GREEN final: **76 pruebas, 0 fallos, 0 omitidas** en `clinerya-messaging` (+38 de `clinerya-core` del `-am`).
- Cobertura (jacoco, `clinerya-messaging/target/site/jacoco/jacoco.csv`): **94,0 % de líneas (328/349), 87,5 % de ramas** del módulo. Lo no cubierto: líneas de `JdbcOutboxStore` que ejecutan SQL real (`append`, `markPublished`, `markDead` reales; solo se verifica SQL con doble), `OutboxConfig.outboxStore`.
- `RabbitBrokerOutboxIT`: con `-Dtest=RabbitBrokerOutboxIT` y sin variable de entorno: `Tests run: 6, Skipped: 6` (omitidas, no aprobadas).
- Compilan sin cambios los consumidores `clinerya-notifications-infra`, `clinerya-accounting-infra`, `clinerya-inventory-infra` (`mvn -o test-compile -pl … -am`: BUILD SUCCESS).
- `DomainEventTopologyTest` (clinerya-app) se ejecutó copiando temporalmente las 5 clases `*RabbitConfig` al módulo messaging: 3 pruebas en verde (toda constante tiene cola enlazada; inventario = topología real; toda cola de consumidor tiene DLX con binding). Las copias se borraron.

Mapa de garantías (plan → prueba):

| Garantía (plan) | Prueba |
|---|---|
| E14/I5: `send` espera el confirm correlacionado; nack, return, timeout → excepción | `RabbitOutboxEventSenderConfirmTest` (9) |
| I5: fila borrada solo tras confirm sin return; un timeout no borra el outbox | `OutboxRelayTest.aTimeoutNeverDeletesTheOutboxRow`, `aDeadEventKeepsItsRowForReplay` |
| E14: N fallos → `dead` + alerta y el relay continúa; el siguiente se entrega | `OutboxRelayTest.aRepeatedlyFailingEvent…` |
| E14: `break` solo ante indisponibilidad global y sin contar intento | `OutboxRelayTest.globalBrokerUnavailability…` |
| `batch-size=1` en bucle, tope 20, una TX por publicación | `OutboxRelaySchedulerTest` (6) |
| Sin payload a ningún nivel (DEBUG/TRACE incluidos), ni en errores/`last_error` | `RabbitOutboxEventSenderLoggingTest.payloadIsNeverLoggedAtAnyLevel`, `failedDeliveries…`, `OutboxRelayTest.errorsStoredAndLogged…`, `RabbitTopologyConfirmsTest` (callback de returns) |
| R-01: inventario por reflexión de todas las constantes; `appointment.confirmed` → `domain.unconsumed` | `DomainEventRoutingInventoryTest`, `EventTopologyTest`, `DomainEventTopologyTest` |
| Cola por clave nueva con `x-dead-letter-exchange` y binding en `jclinical.dlx` | `EventTopologyTest` (fábrica + verificador, positivos y negativos) |
| Alerta si `payments.dlq` > 0 | `DeadLetterDepthMonitorTest` |
| Revisión de `RabbitListenerRetryConfig` | `ConfirmedDeadLetterRecovererTest` (6) |

## 3. Lo que NO se pudo ejecutar o verificar

- **Nada contra RabbitMQ ni PostgreSQL reales** (no hay Docker). Quedan sin ejecutar: confirm/return/nack reales (escritos en `RabbitBrokerOutboxIT`, que se activa con `CLINERYA_IT_RABBIT_HOST`), el timeout real del confirm y «ACK seguido de rollback de la TX» (`@Disabled` con motivo), SQL real de `JdbcOutboxStore` con `SKIP LOCKED`, y la medición de rendimiento del relay (ráfaga de 20 con cola < 50 y p95 < 5 s: Gate 2).
- Las IT escritas contra el broker real **no se han compilado en ejecución**, solo compiladas; pueden requerir ajustes al correrlas por primera vez.
- `clinerya-app` no compila offline (falta `spring-boot-starter-websocket` en `~/.m2`), así que `DomainEventTopologyTest` allí no corrió en su sitio; ver validación por copia arriba. Tampoco se arrancó el contexto completo de la aplicación (no se comprobó el cableado Spring real de `OutboxConfig`/`MessagingAlertsConfig`, solo sus métodos).
- Comportamiento real de `mandatory`/returns con un `CachingConnectionFactory` conectado: solo con dobles.

## 4. Contratos para otros agentes

- Excepciones: `OutboxDeliveryException(Kind{NACK,RETURNED,TIMEOUT,SEND_FAILED}, eventId, routingKey, detail)`, `OutboxBrokerUnavailableException`.
- Alertas: `MessagingAlerts.outboxEventDead(UUID, String, int, String)`, `queueNotEmpty(String, int)`; log `ALERT name=outbox_event_dead|queue_not_empty …` bajo `com.jclinical.messaging.alerts`.
- Colas: `domain.unconsumed`, `payments.dlq` (claves `payment.codi.issued|suspended|confirmed|failed`, `payment.retry.requested|rejected`), `domain.events.dlq` (`fraud.assessment.requested|completed`, `appointment.booking.failed`), todas bindeadas en `jclinical.dlx` por clave literal.
- Para B6/B9/A4/K5: crear colas de consumidor con `EventQueues.consumerQueue(nombre, clave)`; verificar con `TopologyVerifier.violations(colas, bindings, claves)`; **no** declarar otra DLQ para esas claves.
- Si añaden constantes a `DomainEventRoutingKeys`: registrar en `DomainEventRoutingInventory` (con los nombres literales del plan ya cubiertos, no hace falta tocar nada).
- Propiedades: `app.messaging.outbox.{batch-size=1,max-per-cycle=20,max-attempts=5,confirm-timeout-ms=3000,dispatch-delay-ms=500}`, `app.messaging.alerts.{watched-queues,dlq-poll-ms=60000}`.
- `RabbitOutboxEventSender` mantiene los constructores `(RabbitTemplate)`, `(RabbitTemplate, Duration)` y el de Spring `(RabbitTemplate, long)`.

## 5. Archivos fuera de mi alcance tocados

Solo uno, y es un archivo nuevo de prueba: `clinerya-app/src/test/java/com/jclinical/app/messaging/DomainEventTopologyTest.java` (es el único módulo que ve las topologías de todos los módulos). Ningún archivo de producción fuera de `clinerya-messaging`.

## 6. Discrepancias y dudas para el orquestador

1. **Interpretación de «colas con DLX para cada routing key nueva»:** el plan dice en E14 que las colas de consumidor de los eventos nuevos las declaran B6/B9. B15 entrega la fábrica, el verificador y las DLQ con sus bindings; no declara colas de consumidor. Si se prefiere que messaging también las declare, hay que fijar nombres de cola y propietario.
2. **DLQ compartidas:** `payments.dlq` y `domain.events.dlq` son nuevas; si K5/K6 (antifraude/Python) o Automation planean su propia DLQ ligada a esas claves en `jclinical.dlx`, habría mensajes muertos duplicados.
3. **Riesgo de fusión:** si otro agente añade constantes a `DomainEventRoutingKeys` con nombres distintos de los literales del plan, `DomainEventRoutingInventoryTest` fallará hasta registrarlas (intencionado, pero conviene avisarles).
4. **Timeout contado como fallo del evento:** con lentitud global del broker y conexión viva, el evento de cabeza puede apartarse como `dead` tras 5 ciclos (recuperable). El plan lo pide así; alternativa: no contar timeouts si hubo publicaciones exitosas recientes.
5. **`appointment.confirmed`**: confirmado que es la única constante sin cola (verificado por reflexión contra las 5 configs reales); sigue sin consumidor.
6. **Cambio de default** del lote del relay de 100 a 1 (con bucle de hasta 20): era el requisito del plan; ningún `application*.yml` fijaba la propiedad.
7. **Observación:** `RepublishMessageRecoverer` de esta versión (3.2.12) no captura excepciones de `doSend`; el supuesto de que «se perdía en silencio» se debía a que no había confirm ni `mandatory`, no a un `catch`.
8. **Trabajo colateral:** el repo tiene dependencias duplicadas en varios `pom.xml` de `*-infra` (aviso de Maven, previo a este cambio, no tocado).
