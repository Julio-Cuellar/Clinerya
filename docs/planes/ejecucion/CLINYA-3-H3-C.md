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
