# CLINYA-3 H3 — Frente B: emisión asíncrona

## 1. Qué hice, por archivo

- `IssuanceAcceptanceService.java`: aceptación en una transacción corta; reserva de trabajo y publicación `queued`; idempotencia por comando; mide `accepted()` y rechazos de cupo por alcance (`GLOBAL`/`CLINIC`).
- `IssuanceWorker.java`: preflight, antifraude, renovación del hold y barrera `ASSESSING→ISSUING` + `LEASED→CALL_STARTED` antes del único POST. Guarda recibos antes de decidir el estado, atiende recibos tardíos según vigencia/estado, y no vuelve a llamar a Pey tras cruzar la barrera. Añade barrido transaccional de `READY` vencidos: CAS del job, `QUEUED→ISSUE_FAILED` y `failed` con `ACCEPTANCE_DEADLINE_EXPIRED`. Un recibo idéntico ahora es no-op. Mide `chargeCall`, `unknown`, `lateReceipt`.
- `IssuanceAcceptanceServiceTest.java`, `IssuanceWorkerTest.java`: dobles de stores y dependencias; casos de aceptación, idempotencia, capacidad, barrido/race CAS y matriz del worker descrita abajo.
- `IssuanceJobStore.java`: añade `closeExpiredBeforeStart(UUID, Instant)` con default que lanza el mensaje contractual; el store JDBC del frente A debe implementar el CAS `READY→DONE` solo si el deadline venció.
- `IssuanceReasons.java`: código normalizado `ACCEPTANCE_DEADLINE_EXPIRED`.
- `PaymentEventIds.java`: ID determinista del evento `queued` por intent.
- `AsyncIssuanceConfig.java`: enlaza propiedades, valida `PUSH` con error explícito de exclusión del piloto, configura aceptación/worker/ejecutor y resuelve `IssuanceMetricsPort` con `ObjectProvider` + `NOOP` por defecto.
- `IssuanceWorkerScheduler.java`: recupera leases y mide el total recuperado; barre trabajos vencidos antes de reclamar; no acepta nuevos trabajos al iniciar el cierre y espera `shutdown-wait` antes de forzar la parada.
- `CodiIssuanceConfig.java`: activa la ruta legacy solo con async apagado. `CodiIssuanceService.handle` quedó sin cambios.
- `AsyncIssuanceConfigTest.java`, `IssuanceWorkerSchedulerTest.java`: prueba del mensaje de rechazo de `PUSH`, construcción de beans con métricas `NOOP`, barrido/recuperación/cupo de scheduler y espera de cierre con worker lento.

## 2. Pruebas: ROJO → VERDE y resultado real

ROJO observado:

- `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m && mvn -o test -pl clinerya-payments/clinerya-payments-domain -am -Djacoco.skip=true -Dtest=IssuanceWorkerTest -Dsurefire.failIfNoSpecifiedTests=false` — antes del barrido, compilación de pruebas falló porque `IssuanceWorker.sweepExpiredBeforeStart(int)` no existía.
- `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m && mvn -o test -pl clinerya-payments/clinerya-payments-domain -am -Djacoco.skip=true -Dtest=IssuanceWorkerTest#ambiguousResponseBecomesUnknownAndNeverRetries -Dsurefire.failIfNoSpecifiedTests=false` — con intent ya en `UNKNOWN`, falló por la razón esperada: métrica `unknown()` esperada 1, real 0. El worker solo medía la transición `ISSUING→UNKNOWN`, no cada resultado ambiguo.

VERDE:

- `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m && mvn -o test -pl clinerya-payments/clinerya-payments-domain -am -Djacoco.skip=true -Dtest='IssuanceAcceptanceServiceTest,IssuanceWorkerTest' -Dsurefire.failIfNoSpecifiedTests=false` — 28 pruebas, 0 fallas, 0 errores.
- El comando dirigido del ROJO de métrica — 1 prueba, 0 fallas/errores tras contar cada respuesta ambigua.
- `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m && mvn -o test -pl clinerya-payments/clinerya-payments-infra -am -Djacoco.skip=true -Dtest='AsyncIssuanceConfigTest,IssuanceWorkerSchedulerTest' -Dsurefire.failIfNoSpecifiedTests=false` — 6 pruebas, 0 fallas, 0 errores.
- JaCoCo, sin `-Djacoco.skip`, con `mvn -o test -pl clinerya-payments/clinerya-payments-domain,clinerya-payments-infra -am -Dtest='IssuanceAcceptanceServiceTest,IssuanceWorkerTest,AsyncIssuanceConfigTest,IssuanceWorkerSchedulerTest' -Dsurefire.failIfNoSpecifiedTests=false`: instrucciones cubiertas, por clase: `IssuanceWorker` 84.2%, `IssuanceAcceptanceService` 94.6%, `AsyncIssuanceConfig` 90.6%, `IssuanceWorkerScheduler` 82.1% (todas ≥80%).
- Verificación solicitada: `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m && mvn -o test -pl clinerya-payments/clinerya-payments-domain,clinerya-payments/clinerya-payments-infra -am -Djacoco.skip=true -Dmaven.test.failure.ignore=true` — Payments domain 459 pruebas: 0 fallas/errores; Payments infra 232: 0 fallas/errores. El reactor termina `BUILD SUCCESS`, pero `clinerya-messaging` tiene 1 fallo en `DomainEventRoutingInventoryTest.newPaymentFraudAndBookingKeysAreListedWithExactLiteralNames`, por la nueva routing key `payment.codi.queued` (ajeno al frente B y esperado por el brief).
- Arquitectura: `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m && mvn -o test -pl clinerya-app -am -Djacoco.skip=true -Dtest='*ArchTest,DomainEventTopologyTest' -Dsurefire.failIfNoSpecifiedTests=false` — 15 pruebas, 0 fallas/errores; `BUILD SUCCESS`.

Matriz del worker cubierta con dobles en memoria:

- Hold `Rejected`, expirado antes de preflight y renovado demasiado corto: falla antes de barrera, cero POST.
- Antifraude `ALLOW` (camino feliz), `REVIEW`, `BLOCK` y excepción: solo `ALLOW` llega a Pey.
- Pérdida de lease al cruzar la barrera y token con generación antigua: no cruza la barrera ni manda POST.
- Recuperación antes de barrera sin POST anterior; trabajo que ya cruzó `CALL_STARTED` no se reclama para un segundo POST.
- 201 normal; 201 tardío con `UNKNOWN`/hold vigente/margen suficiente (`UNKNOWN→ISSUED` y evento); sin margen o hold vencido (recibo guardado, revisión, sin `issued`); pago o revisión prevalecen (solo evidencia); duplicado idéntico no-op; hash distinto conflicto/revisión.
- 429, 5xx, timeout y 2xx incompleto se representan con `PeyChargeResult.Unknown` (el mapeo HTTP pertenece al frente C): cada caso manda exactamente un POST, pasa a `UNKNOWN` y una segunda invocación no reintenta.
- Saturación global y por clínica no escribe intent/job/evento y mide scope; cuenta Pey ausente y monto superior al límite fallan antes de POST.
- Scheduler: recupera leases, llama al barrido de vencidos y espera por un worker lento hasta `shutdown-wait`; también cubre error de store y rechazo del executor.
- `PUSH`: H3 lo rechaza al arrancar con async activo; prueba verifica el texto `H3: el canal PUSH queda fuera del piloto de emisión asíncrona`.

## 3. No ejecutado y límites

- No se ejecutaron ITs PostgreSQL: frente B no implementa persistencia JDBC; `closeExpiredBeforeStart` queda como contrato para el frente A.
- No se llamó a Pey ni a otra API real. Los cuatro estados de transporte ambiguo se modelan con el resultado `Unknown`; su clasificación del status HTTP se verifica en el frente C.
- La carrera de fencing se simula mediante generaciones distintas en el doble, sin hilos concurrentes ni PostgreSQL. El cierre lento se simula con un worker bloqueado, no con un `HttpServer` de Pey.
- El `maven.test.failure.ignore=true` integral deja un fallo conocido en inventario de routing keys del módulo messaging; no se declara verde integral.

## 4. Pedidos a otros frentes / decisiones del supervisor

- Frente A: implementar en `JdbcIssuanceJobStore` el método de puerto agregado, `closeExpiredBeforeStart(UUID, Instant)`, como CAS atómico `READY→DONE` condicionado a deadline vencido.
- Supervisor/frente responsable de messaging: actualizar `DomainEventRoutingInventoryTest` para listar `payment.codi.queued`; esa fue la única prueba fallida en la verificación integral.
- H2: sigue pendiente el CAS de renovación del hold sobre `AppointmentRequest`; el worker usa el `HoldRenewal.Renewed.expiresAt()` confirmado por Agenda.
- Para un seguimiento de extracción común con la ruta legacy, reglas duplicadas por el worker: validación de deadline; lookup/estado de cuenta Pey; lookup de política y cálculo/clamp de TTL; límite de cargo; petición y decisión antifraude; renovación/margen del hold; construcción/validación de `PeyChargeRequest`; mapeo de códigos seguros y resultado Pey. No se cambió `CodiIssuanceService.handle`.

## 5. Mensaje de commit propuesto

`CLINYA-3 B: completa matriz y recuperación del worker asíncrono`

RED: pruebas primero fallaron por ausencia del barrido y por no contar `UNKNOWN` tardío; GREEN: 28 pruebas de dominio, 6 de infraestructura, cobertura ≥80% en las cuatro clases y 15 pruebas de arquitectura. Suites Payments: 459 + 232 sin fallos; inventario de routing keys en messaging mantiene 1 fallo ajeno. Sin IT PostgreSQL; pendiente implementación JDBC de A.
