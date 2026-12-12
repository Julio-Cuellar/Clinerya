# B15 — Endurecimiento del módulo compartido `clinerya-messaging` (regla 1.5)

Plan CLINYA-2 v4.19, fila B15 de §8, E14, I5, §9 «Pérdida de eventos en el broker». Rama `CLINYA-2-b15-messaging`.
Autorización 1.3: instrucción directa de Julio Cuellar en sesión. `clinerya-messaging` es un módulo compartido:
este documento registra el cambio, las alternativas consideradas y los contratos que otros módulos deben respetar.

## 1. Qué cambia

| Área | Antes | Ahora |
|---|---|---|
| `RabbitOutboxEventSender.send` | `convertAndSend` sin esperar nada; el relay borraba la fila aunque el broker no hubiera confirmado | publica con `CorrelationData(eventId)` y espera el *confirm* de ese mensaje (timeout 3 s, `app.messaging.outbox.confirm-timeout-ms`); nack, return (sin ruta) y timeout lanzan `OutboxDeliveryException`; conexión/canal caído lanza `OutboxBrokerUnavailableException` |
| Plantilla `RabbitTemplate` | sin confirms ni `mandatory` | `CachingConnectionFactory` con confirms `CORRELATED` y returns; plantilla `mandatory`; callback de returns que registra exchange, clave y código, nunca el cuerpo |
| `OutboxRelay` | un fallo hacía `markFailed` + `break` siempre; un evento envenenado bloqueaba todo el outbox | fallo atribuible al evento: `markFailed` + corte del ciclo; al N-ésimo fallo (5, `app.messaging.outbox.max-attempts`) pasa a `dead` con alerta y el relay **continúa** con la fila siguiente; `break` sin contar intento solo ante indisponibilidad global |
| `OutboxRelayScheduler` | `@Transactional`, lote 100 | `batch-size=1` en bucle, tope duro de 20 publicaciones por ciclo (`max-per-cycle` no puede superarlo), una transacción por publicación |
| Logs | el payload salía en DEBUG; los errores de Jackson (que citan valores) iban al log y a `last_error` | el payload no se escribe a ningún nivel; `last_error` y logs llevan solo ids, clave de ruteo y nombres de clase |
| Routing keys | `appointment.confirmed` sin cola; sin inventario | `DomainEventRoutingInventory` + prueba por reflexión; cola `domain.unconsumed` (TTL 7 días, 10 000 mensajes) con binding explícito por clave sin consumidor |
| Eventos nuevos | sin DLQ | `payments.dlq` (`payment.codi.*`, `payment.retry.*`) y `domain.events.dlq` (`fraud.assessment.*`, `appointment.booking.failed`) con un binding en `jclinical.dlx` por clave; `EventQueues` y `TopologyVerifier` para las colas de consumidor |
| Alertas | ninguna | `MessagingAlerts` (interfaz) + `LoggingMessagingAlerts` (ERROR estructurado `ALERT name=... key=value`, logger `com.jclinical.messaging.alerts`); `DeadLetterDepthMonitor` alerta cada 60 s mientras `payments.dlq`, `domain.events.dlq` o `domain.unconsumed` tengan mensajes |
| `RabbitListenerRetryConfig` | `RepublishMessageRecoverer` publicaba a la DLX sin confirm: si el broker lo rechazaba o el DLX no tenía binding, el listener lo daba por procesado y el mensaje se perdía | `ConfirmedDeadLetterRecoverer`: espera el confirm y verifica returns; si falla lanza `ImmediateRequeueAmqpException` y el mensaje vuelve a su cola |

Esquema del outbox: `messaging.outbox_events` (V56) ya tiene `attempts`, `last_error` y `dead_at`; **no hace falta la
migración `V20261212_1300__messaging_outbox_dead.sql`** y no se creó. `JdbcOutboxStore.claimBatch` ahora lee también
`attempts` (el record `OutboxEvent` gana el componente `attempts`; se conserva el constructor de 5 argumentos).

## 2. Contratos públicos (compatibles con los consumidores actuales)

- `OutboxEventSender.send(UUID, String, Object)`: firma intacta. Ahora **lanza** si no hay confirm correlacionado.
- `OutboxStore`: firma intacta. `OutboxRelay` conserva `relay(int)` (devuelve entregados) y los constructores de 3 argumentos.
- `OutboxRelayScheduler`: se elimina el constructor de 1 argumento y `@Value` por campo (solo lo instancia `OutboxConfig`; verificado con `grep -r` que ningún módulo lo usa).
- `RabbitListenerRetryConfig.deadLetterRecoverer(RabbitTemplate)` sigue devolviendo `RepublishMessageRecoverer` (ahora el subtipo confirmado).
- Nuevos: `MessagingAlerts`, `OutboxDeliveryException(Kind)`, `OutboxBrokerUnavailableException`, `EventQueues`, `TopologyVerifier`, `DomainEventRoutingInventory`, `NewEventRoutingKeys`, `DomainEventsTopologyNames`.
- Nombres de colas: `domain.unconsumed`, `payments.dlq`, `domain.events.dlq`.

Consumidores compilados tras el cambio: `clinerya-notifications-infra`, `clinerya-accounting-infra`, `clinerya-inventory-infra` (los demás módulos solo usan `DomainEventPublisherPort`).

**Reglas para quienes añadan eventos o colas:**
1. Una constante nueva en `DomainEventRoutingKeys` debe registrarse en `DomainEventRoutingInventory` (`CONSUMED` con su módulo, o `UNCONSUMED`); si no, `DomainEventRoutingInventoryTest` falla (es el aviso de que `mandatory` devolvería ese evento).
2. Las colas de consumidor de las claves nuevas (B6/B9/A4/K5) se crean con `EventQueues.consumerQueue(nombre, clave)` y `EventQueues.bindToDomainEvents`, y se verifican con `TopologyVerifier.violations(...)`.
3. **No declarar otra DLQ ligada a esas claves en `jclinical.dlx`**: un direct exchange entrega a cada cola enlazada y cada mensaje muerto se duplicaría. Usar `payments.dlq` / `domain.events.dlq`.
4. Cuando una clave de `UNCONSUMED` gane consumidor, moverla a `CONSUMED`.

## 3. Alternativas consideradas

| Decisión | Elegida | Descartada y por qué |
|---|---|---|
| Rutas de eventos sin consumidor | bindings explícitos a `domain.unconsumed` | *alternate-exchange*: depende de una política operativa fuera del repositorio y de redeclarar el exchange (`PRECONDITION_FAILED`); plan E14 |
| Confirm | síncrono y correlacionado por evento, lote 1 | confirms asíncronos por lote: más rendimiento, pero el relay no sabría qué fila borrar tras un nack parcial y se perdería el orden (ALG-04/N-12; el rendimiento se mide en Gate 2) |
| Detección de «sin ruta» | `CorrelationData.getReturned()` por mensaje | `ReturnsCallback` global que marca estado compartido: carreras entre hilos y no atribuye el return al evento |
| Fallo repetido de un evento | `dead` tras N fallos + continuar; `break` solo si el broker está caído | `break` siempre (un evento bloquea el outbox de toda la app) o saltar siempre (rompe el orden de los demás) |
| Intentos por indisponibilidad global | no cuentan | contarlos: una caída larga del broker apartaría eventos sanos |
| Alerta | interfaz `MessagingAlerts` + log ERROR estructurado | Micrometer directo: el módulo no depende de métricas hoy; la interfaz permite enchufar una implementación sin tocar el relay |
| DLQ de los eventos nuevos | `payments.dlq` y `domain.events.dlq` en messaging | una DLQ por módulo consumidor: duplica mensajes en el DLX direct y el alerta de `payment.*` quedaría repartida |
| Republicación a DLX fallida | reencolar (`ImmediateRequeueAmqpException`) | rechazar sin reencolar: depende del mismo DLX que acaba de fallar y el mensaje se descartaría |
| Lote por transacción | `TransactionTemplate` por iteración | `@Transactional` sobre todo el ciclo: un ACK seguido de rollback duplicaría hasta 20 eventos |

## 4. Operación

- **Alerta de evento `dead`:** `ALERT name=outbox_event_dead eventId=… routingKey=… attempts=… reason=…` (logger `com.jclinical.messaging.alerts`). La fila **no se borra**. Tras corregir la causa (p. ej. falta un binding) se reencola con
  `UPDATE messaging.outbox_events SET dead_at = NULL, attempts = 0 WHERE id = :id;` y el relay la entrega con su `seq` original (llegará tarde: los consumidores son idempotentes y sin supuesto de orden, I6). No imprimir `payload` al revisar.
- **Alerta de cola:** `ALERT name=queue_not_empty queue=… depth=…`. `payments.dlq` con profundidad > 0 es un cobro o confirmación sin procesar: revisar el motivo en las cabeceras `x-exception-*` y reinyectar los mensajes en `jclinical.domain.events` con la clave de `x-original-routingKey` (Shovel o consumir y republicar con confirm).
- **`domain.unconsumed`:** buzón temporal (no archivo). Sus mensajes expiran a los 7 días; para recuperarlos hay que reinyectarlos en `jclinical.domain.events` una vez que exista el consumidor, con la misma clave de ruteo.
- **Propiedades (todas opcionales):** `app.messaging.outbox.batch-size` (1), `max-per-cycle` (20, tope duro 20), `max-attempts` (5), `confirm-timeout-ms` (3000), `dispatch-delay-ms` (500); `app.messaging.alerts.watched-queues`, `dlq-poll-ms` (60000).

## 5. Riesgos conocidos

1. Una lentitud global del broker que produzca *timeouts* con la conexión viva se cuenta como fallo del evento: tras 5 ciclos el evento de cabeza pasa a `dead` (recuperable con el `UPDATE` anterior). Se acepta porque el plan pide apartar tras N fallos correlacionados (timeout incluido) y la alerta lo hace visible.
2. Un timeout puede dejar el mensaje ya aceptado por el broker: el reintento lo duplica (al-menos-una-vez, I6).
3. Un evento envenenado retrasa a los demás hasta `max-attempts` ciclos (≈ 5 × (3 s de confirm + 0,5 s de espera) ≈ 17,5 s en el peor caso). Dentro de la holgura de `T_entrega = 120 s` de I12.
4. `domain.unconsumed` usa el desbordamiento por defecto (`drop-head`): al superar 10 000 mensajes se descartan los más antiguos; la alerta se dispara desde el primer mensaje.
5. Relay único (ALG-04): `FOR UPDATE SKIP LOCKED` con lote 1 permitiría que una segunda instancia adelantara a una fila bloqueada. No desplegar un segundo relay sin lease por agregado.
6. Las propiedades Spring `spring.rabbitmq.publisher-confirm-type`/`publisher-returns` no son necesarias mientras el `ConnectionFactory` sea `CachingConnectionFactory` (el bean de plantilla los activa); con otro tipo de factory deben fijarse por propiedades.

## 6. Pruebas

Unitarias con dobles (sin broker): `RabbitOutboxEventSenderConfirmTest`, `RabbitOutboxEventSenderLoggingTest`, `OutboxRelayTest`, `OutboxRelaySchedulerTest`, `JdbcOutboxStoreTest`, `RabbitTopologyConfirmsTest`, `ConfirmedDeadLetterRecovererTest`, `DomainEventRoutingInventoryTest`, `EventTopologyTest`, `DeadLetterDepthMonitorTest`, `MessagingWiringConfigTest`, `RabbitMessagingConfigTest`.
Con broker real (**no ejecutadas aquí**): `RabbitBrokerOutboxIT` (se activa con `CLINERYA_IT_RABBIT_HOST`), más los casos `@Disabled` documentados (timeout real del confirm, ACK seguido de rollback). `DomainEventTopologyTest` en `clinerya-app` carga la topología real de todos los módulos.
