# CLINYA-3 H3 — Frente C

## 1. Hecho por archivo

- `HttpPeyClient`: los HTTP 400/429 ahora se clasifican como `Unknown`; 401/403 mantienen `Rejected`. Las respuestas QR envían `generateImage=false` y se genera PNG local desde `qrString` si Pey no entrega una imagen PNG válida.
- `PeyQrPng` (nuevo) y `clinerya-payments-infra/pom.xml`: renderizado QR con ZXing 3.5.4, ya presente en el repositorio Maven local; salida PNG limitada a 256 KiB y contenido máximo de 4.000 caracteres.
- `PeyClientConfiguration` y `PaymentJobsConfig`: defaults de conexión/lectura/total pasan a 3.000/55.000/60.000 ms; B12 valida `orphan-after` contra el timeout total de 60 s.
- `RequestResolvedListener` y `RetryRequestedListener`: se añadió condición de flag raíz async apagado/default para la ruta legacy.
- `AsyncRequestResolvedListener`, `AsyncRetryRequestedListener`, `IntakeGate`, `AsyncIssuanceIntakeConfig` (nuevos) y `PaymentsRabbitConfig`: listeners async con ACK después de `accept`, manejo de cupo/DB transitoria con pausa/requeue, compuerta que reanuda al caer el backlog y fábrica exclusiva con ACK manual, prefetch 1 y concurrencia fija 2.
- `MicrometerIssuanceMetrics` y `PaymentsMetricsConfig` (nuevos): implementación del puerto y bean opcional. Cada medidor usa únicamente las claves `provider`, `outcome`, `channel`; valores externos se reducen a códigos permitidos.
- Pruebas: `HttpPeyClientTest`, `PeyClientConfigurationTest`, `PeyQrPngTest`, `AsyncRequestResolvedListenerTest` y `MicrometerIssuanceMetricsTest`.

## 2. Pruebas (ROJO → VERDE)

- ROJO observado antes de modificar Pey/config: `mvn -o test -pl clinerya-payments/clinerya-payments-infra -am -Djacoco.skip=true -Dtest=HttpPeyClientTest,PeyClientConfigurationTest -Dsurefire.failIfNoSpecifiedTests=false`. Fallaron exactamente las aserciones nuevas que esperaban HTTP 400 → `Unknown` y default read timeout 55.000 ms; el código aún producía `Rejected` y 15.000 ms.
- ROJO de render QR: `mvn -o test -pl clinerya-payments/clinerya-payments-infra -am -Djacoco.skip=true -Dtest=PeyQrPngTest,HttpPeyClientTest,PeyClientConfigurationTest -Dsurefire.failIfNoSpecifiedTests=false`. Falló la compilación de `PeyQrPngTest` porque el renderer todavía no existía.
- VERDE selectivo: `mvn -o test -pl clinerya-payments/clinerya-payments-infra -am -Djacoco.skip=true -Dtest=PeyQrPngTest,HttpPeyClientTest,PeyClientConfigurationTest,MicrometerIssuanceMetricsTest -Dsurefire.failIfNoSpecifiedTests=false` — 31 tests, 0 fallos.
- VERDE de intake y relay existente: `mvn -o test -pl clinerya-payments/clinerya-payments-infra,clinerya-messaging -am -Djacoco.skip=true -Dtest=AsyncRequestResolvedListenerTest,PaymentsRabbitConfigTest,RequestResolvedListenerTest,RetryRequestedListenerTest,OutboxRelayTest -Dsurefire.failIfNoSpecifiedTests=false` — 15 tests de Payments, 0 fallos. El selector no corrió `OutboxRelayTest` por su ubicación de módulo; por eso se ejecutó aparte.
- Suite completa de Payments/Messaging: `mvn -o test -pl clinerya-payments/clinerya-payments-infra,clinerya-messaging -am -Djacoco.skip=true -Dmaven.test.failure.ignore=true` — Payments Infra reportó 232 tests, 0 fallos/errores. Los XML del reactor sumaron 308 tests y 1 fallo: `DomainEventRoutingInventoryTest.newPaymentFraudAndBookingKeysAreListedWithExactLiteralNames` espera la lista antigua y no incluye `payment.codi.queued`; al estar activo `maven.test.failure.ignore`, Maven terminó verde pese a ese fallo.
- VERDE arquitectura: `mvn -o test -pl clinerya-app -am -Djacoco.skip=true -Dtest='*ArchTest,DomainEventTopologyTest' -Dsurefire.failIfNoSpecifiedTests=false` — 15 tests, 0 fallos/errores.
- VERDE explícito del relay existente: `mvn -o test -pl clinerya-messaging -am -Djacoco.skip=true -Dtest=OutboxRelayTest -Dsurefire.failIfNoSpecifiedTests=false` — 12 tests, 0 fallos/errores.

## 3. No ejecutado

- ITs con Rabbit/PostgreSQL y `CodiIssuanceFlowIT`: el frente no modificó persistencia y no se creó base temporal ni se inició un broker falso.
- La falla `DomainEventRoutingInventoryTest` no se corrigió porque inventario/topología compartida no forma parte de los archivos asignados al frente C; el test de arquitectura obligatorio `DomainEventTopologyTest` sí pasó.
- Pruebas HTTP adicionales de Pey para timeout/reset/incompleto se mantienen en `HttpPeyClientTest`; no hubo conexiones a Pey real ni a APIs externas.
- No se añadió una prueba nueva de agotamiento exactamente cinco intentos para `payment.codi.queued`; el relay conserva su comportamiento general actual. La parte de replay operativo requiere una operación de store que no está en la lista de archivos del frente C.

## 4. Pedidos / decisiones para supervisor y otros frentes

- **Frente B:** verificar el cableado de los listeners legacy en `CodiIssuanceConfig`. Los listeners llevan `@ConditionalOnProperty` en su clase, pero se construyen desde métodos `@Bean`; la condición debe aplicarse también al factory method para garantizar que root=true no registre consumidores legacy junto con los nuevos. No modifiqué `CodiIssuanceConfig`, asignado al frente B.
- **Frente B:** conectar `IssuanceMetricsPort` en la configuración del worker/aceptación y pasar canal real si se habilita PUSH; la implementación actual etiqueta canal QR, que es el valor inicial del piloto.
- **Supervisor / dueño de OutboxStore:** agregar replay explícito para filas dead y su prueba tras agotar 5 fallos de `payment.codi.queued`/eventos críticos. `OutboxRelay` conserva dead en la tabla y alerta, pero la interfaz `OutboxStore` actual carece de operación replay; el frente C no edita JDBC stores según el reparto.
- **Decisión de ACK:** confirmar en broker real falso que el requeue manual seguido de `stop()` del listener no produce reentregas en bucle durante la ventana de apagado. Solo se verificó unitariamente que se pausa, hace NACK requeue y no ACK.
- **Pendiente H2 del contrato:** falta el CAS de renovación del hold sobre `AppointmentRequest`; está fuera de esta entrega.

## 5. Mensaje de commit propuesto

**Título:** `CLINYA-3 C: agrega intake async y endurece Pey`

**Cuerpo:**

```text
RED: las pruebas nuevas observaban 400 como Rejected y defaults de Pey de 15/20 s; el renderer QR local no existía.
GREEN: 400/429 pasan a Unknown, timeouts quedan en 3/55/60 s, QR PNG se genera localmente y el intake async confirma tras accept.
Verificados 232 tests Payments Infra y 15 pruebas de arquitectura; OutboxRelayTest: 12 verdes.
Pendiente: replay explícito del outbox y validación de consumidores legacy en CodiIssuanceConfig.
No ejecutado: ITs Rabbit/PostgreSQL y flujo integrado H3; queda falla de inventario existente por la nueva clave queued.
```

## C2 — Replay de outbox crítico e inventario

### 1. Hecho por archivo

- `clinerya-messaging/src/test/java/com/jclinical/messaging/topology/DomainEventRoutingInventoryTest.java`: la lista exacta incluye `payment.codi.queued`; el inventario sigue fallando ante claves omitidas, sobrantes o no literales.
- `clinerya-messaging/src/main/java/com/jclinical/messaging/outbox/OutboxRelay.java`: reconoce `appointment.request.resolved`, `payment.retry.requested` y todas las claves `payment.codi.*`; aplica backoff exponencial de 2, 4, 8, 16 s (máximo 300 s), alarma al cuarto de cinco intentos y límite de cinco antes de `dead`. Expone replay por ID y lote, con backoff inicial de 2 s y log de ID/conteo sin payload. Las rutas ordinarias conservan su política inmediata.
- `clinerya-messaging/src/main/java/com/jclinical/messaging/outbox/OutboxStore.java` y `JdbcOutboxStore.java`: nuevos métodos de fallo con vencimiento y replay idempotente por ID/lote. El vencimiento UTC se guarda en el campo existente `last_error` (`retry-at=...|motivo`); la selección PostgreSQL excluye eventos en backoff y no deja que eventos posteriores adelanten al crítico que espera. Replay solo actualiza filas `dead`, reinicia `attempts=0` y aplica backoff. Sin migración.
- `clinerya-messaging/src/main/java/com/jclinical/messaging/alerts/MessagingAlerts.java` y `LoggingMessagingAlerts.java`: alerta anticipada `outbox_critical_retry` con ID, routing key, intentos y backoff.
- `clinerya-messaging/src/test/java/com/jclinical/messaging/outbox/InMemoryOutboxStore.java`, `OutboxRelayTest.java` y `JdbcOutboxStoreTest.java`: cubren cinco fallos críticos, alarma previa a dead, replay y una entrega con el mismo eventId; verifican que la política ordinaria no cambia y el SQL de replay.
- `clinerya-messaging/src/test/java/com/jclinical/messaging/outbox/JdbcOutboxStoreIT.java` y `clinerya-messaging/pom.xml`: IT con PostgreSQL real para backoff persistente, replay idempotente por ID y replay limitado por lote; driver PostgreSQL solo en test.

### 2. Pruebas (ROJO → VERDE)

- ROJO inventario: `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-messaging -am -Djacoco.skip=true -Dtest=DomainEventRoutingInventoryTest -Dsurefire.failIfNoSpecifiedTests=false` — 5 tests, 1 fallo: la lista esperada no incluía `payment.codi.queued`, detectado por reflexión.
- ROJO del contrato de replay: `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-messaging -am -Djacoco.skip=true -Dtest=OutboxRelayTest,DomainEventRoutingInventoryTest -Dsurefire.failIfNoSpecifiedTests=false` — compilación fallida porque aún faltaban el constructor con `Clock`, `replayDead` y el callback de alarma.
- VERDE selectivo + IT: `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m MESSAGING_IT_JDBC_URL=jdbc:postgresql://localhost:55432/h3c_c2_outbox MESSAGING_IT_JDBC_USER=postgres MESSAGING_IT_JDBC_PASSWORD=root; mvn -o test -pl clinerya-messaging -am -Djacoco.skip=true -Dtest=OutboxRelayTest,JdbcOutboxStoreTest,JdbcOutboxStoreIT,DomainEventRoutingInventoryTest -Dsurefire.failIfNoSpecifiedTests=false` — 25 tests, 0 fallos/errores; incluye 2 tests PostgreSQL.
- Suite requerida: `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m MESSAGING_IT_JDBC_URL=jdbc:postgresql://localhost:55432/h3c_c2_outbox MESSAGING_IT_JDBC_USER=postgres MESSAGING_IT_JDBC_PASSWORD=root; mvn -o test -pl clinerya-messaging,clinerya-payments/clinerya-payments-infra -am -Djacoco.skip=true -Dmaven.test.failure.ignore=true` — BUILD SUCCESS, Payments Infra 232 tests, Core 48 tests, Messaging y los demás módulos del reactor sin fallos reportados. El IT se ejecutó de forma explícita en el comando selectivo.
- Arquitectura: `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-app -am -Djacoco.skip=true -Dtest='*ArchTest,DomainEventTopologyTest' -Dsurefire.failIfNoSpecifiedTests=false` — los 12 tests `*ArchTest` pasaron; los 3 casos de `DomainEventTopologyTest` dieron ERROR al crear `paymentsIntakeListenerContainerFactory` porque falta un bean `RetryOperationsInterceptor` en ese contexto. No fue una aserción de topología ni del outbox; requiere revisión del cableado de Payments fuera de `clinerya-messaging`.

### 3. No ejecutado

- `RabbitBrokerOutboxIT`: no se requiere broker para validar el store y no se modificó topología Rabbit.
- JaCoCo: los comandos de verificación requeridos fijan `-Djacoco.skip=true`.

### 4. Pedidos a otros frentes / decisiones del supervisor

- No se requieren cambios en Payments ni Automation. El supervisor debe decidir si en una iteración posterior prefiere una columna `available_at`; C2 persiste el vencimiento en `last_error` para evitar migración fuera del frente.
- Supervisor / Frente C: revisar el fallo de arranque anotado para `DomainEventTopologyTest`; `PaymentsRabbitConfig` requiere `RetryOperationsInterceptor` y el contexto de arquitectura no lo provee.
- El replay queda expuesto en `OutboxRelay.replayDead(eventId)` y `replayDeadBatch(limit)`. El despliegue debe invocarlo desde el mecanismo administrativo aprobado y vigilar `outbox_event_dead` / `outbox_critical_retry`.

### 5. Mensaje de commit propuesto

**Título:** `CLINYA-3 C2: agrega replay seguro y backoff al outbox crítico`

```text
RED: el inventario exacto fallaba por payment.codi.queued; faltaban replay y backoff persistente para dead.
GREEN: inventario exacto actualizado; rutas críticas usan backoff, alarma previa al quinto fallo y replay idempotente por ID/lote.
Verificados: 25 tests selectivos con PostgreSQL; suite Messaging/Payments Infra sin fallos y 12 tests ArchTest verdes.
Bloqueo verificación: los 3 tests DomainEventTopologyTest fallaron al inicializar PaymentsRabbitConfig por RetryOperationsInterceptor ausente.
No ejecutado: RabbitBrokerOutboxIT y cobertura JaCoCo; no se necesita broker y los comandos omiten JaCoCo.
```
