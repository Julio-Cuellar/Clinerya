# CLINYA-3 H3 — Frente E: verificación integrada

## 1. Qué hice, por archivo

- `AsyncIssuanceFlowIT.java`: añade integración con PostgreSQL real y `HikariDataSource` de dos conexiones para aceptación, stores JDBC y worker. Pey es un doble local que bloquea y tarda 3 s; eventos se registran en una tabla de prueba dentro de la transacción.
- `AsyncIssuanceConfig.java` (**bug de cableado originado en el frente B**): agrega el bean `IssuanceStore` JDBC condicionado al modo async. Sin él, la aceptación y el worker no podían construirse al activar la bandera.
- `AsyncIssuanceConfigTest.java`: verifica la selección excluyente de listeners/servicios legacy y async, arranque del worker y fallo claro al configurar `PUSH`.

## 2. Pruebas: ROJO → VERDE

- **ROJO de cableado** — `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m PAYMENTS_IT_JDBC_URL=jdbc:postgresql://localhost:55432/h3e_flow PAYMENTS_IT_JDBC_USER=postgres PAYMENTS_IT_JDBC_PASSWORD=root; mvn -o test -pl clinerya-payments/clinerya-payments-infra -am -Djacoco.skip=true -Dtest=AsyncIssuanceFlowIT,AsyncIssuanceConfigTest -Dsurefire.failIfNoSpecifiedTests=false`. El contexto async falló porque faltaba un bean `IssuanceStore`; Spring reportó `NoSuchBeanDefinitionException` al crear `issuanceAcceptancePort`.
- **VERDE integrado** — el mismo comando, tras agregar `asyncIssuanceStore`: `BUILD SUCCESS`, 14 pruebas (8 del flujo y 6 de configuración en esa ejecución), cero fallos/errores.
- **VERDE de cupos 4/1 con seis trabajos y tres clínicas** — `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m PAYMENTS_IT_JDBC_URL=jdbc:postgresql://localhost:55432/h3e_flow PAYMENTS_IT_JDBC_USER=postgres PAYMENTS_IT_JDBC_PASSWORD=root; mvn -o test -pl clinerya-payments/clinerya-payments-infra -am -Djacoco.skip=true -Dtest=AsyncIssuanceFlowIT#sixQueuedJobsAcrossThreeClinicsHonorFourGlobalAndOnePerClinicInflightCaps -Dsurefire.failIfNoSpecifiedTests=false` — `BUILD SUCCESS`, 1 prueba, cero fallos/errores.
- **Suite solicitada de integración** — `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m PAYMENTS_IT_JDBC_URL=jdbc:postgresql://localhost:55432/h3e_flow PAYMENTS_IT_JDBC_USER=postgres PAYMENTS_IT_JDBC_PASSWORD=root AUTOMATION_IT_JDBC_URL=jdbc:postgresql://localhost:55432/h3e_flow AUTOMATION_IT_JDBC_USER=postgres AUTOMATION_IT_JDBC_PASSWORD=root MESSAGING_IT_JDBC_URL=jdbc:postgresql://localhost:55432/h3e_flow MESSAGING_IT_JDBC_USER=postgres MESSAGING_IT_JDBC_PASSWORD=root; mvn -o test -pl clinerya-app -am -Djacoco.skip=true` — `BUILD SUCCESS`. XML Surefire final: 3.081 pruebas, 0 fallos, 0 errores, 1 omitida; Payments Infra reportó 240/240 sin fallos.
- **Arquitectura/topología** — `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m PAYMENTS_IT_JDBC_URL=jdbc:postgresql://localhost:55432/h3e_flow PAYMENTS_IT_JDBC_USER=postgres PAYMENTS_IT_JDBC_PASSWORD=root AUTOMATION_IT_JDBC_URL=jdbc:postgresql://localhost:55432/h3e_flow AUTOMATION_IT_JDBC_USER=postgres AUTOMATION_IT_JDBC_PASSWORD=root MESSAGING_IT_JDBC_URL=jdbc:postgresql://localhost:55432/h3e_flow MESSAGING_IT_JDBC_USER=postgres MESSAGING_IT_JDBC_PASSWORD=root; mvn -o test -pl clinerya-app -am -Djacoco.skip=true -Dtest='*ArchTest,DomainEventTopologyTest' -Dsurefire.failIfNoSpecifiedTests=false` — `BUILD SUCCESS`, 15 pruebas, cero fallos/errores.
- `python3 tools/migrations/check_migrations.py` — `Migraciones OK (102 archivos, 0 nuevos)`. `git diff --check` — sin errores.

La integración cubre: aceptación con intent `QUEUED` y job `READY`; reversión ante saturación sin intent/comando persistidos; solicitud lenta sin transacción ni conexión Hikari retenida y exactamente un POST; respuesta aceptada tardía con recibo conservado y sin publicar `issued`; crash simulado antes de barrera con recuperación/fencing y un POST; estado `CALL_STARTED` tras crash sin reclamo ni POST repetido; competencia de dos workers; cupos 4 global/1 por clínica; y barrido de `READY` vencido a `ISSUE_FAILED` con `payment.codi.failed`/`ACCEPTANCE_DEADLINE_EXPIRED`.

## 3. No ejecutado y límites

- No se usó un broker RabbitMQ real ni se publicaron eventos al outbox real: la prueba del worker registra eventos en una tabla PostgreSQL de prueba que comparte transacción. Los listeners se verificaron por cableado de contexto, no mediante entrega/ACK del broker.
- No se llamó a Pey ni a APIs externas. El tiempo de respuesta y el 201 tardío se simularon con el doble del puerto `PeyClientProvider`.
- El crash posterior a `CALL_STARTED` se simula confirmando estado/job y re invocando el worker; no mata un proceso después de escribir en un socket HTTP ni valida la alarma operativa única de B12.
- No se midió cobertura JaCoCo. La corrida integral especificada omite JaCoCo (`-Djacoco.skip=true`).

## 4. Pedidos a otros frentes / decisiones del supervisor

- **Frente B / supervisor:** integrar y probar con `PaymentJobsService` el cierre de `CALL_STARTED` huérfano (`UNKNOWN`/revisión) y la alerta operativa única; el IT solo verifica que el worker no repite POST y que el job queda en revisión.
- **Frentes B/C / supervisor:** conservar una prueba posterior con Rabbit y outbox real que confirme atomicidad del evento queued/issued/failed junto a las filas JDBC y el ACK tras commit. No se usó broker en este frente.
- Mantener como pendiente el CAS H2 de renovación del hold en `AppointmentRequest`, según el contrato común.

## 5. Mensaje de commit propuesto

**Título:** `CLINYA-3 E: valida integración PostgreSQL del flujo async`

```text
RED: el contexto con async=true no arrancaba porque faltaba el bean IssuanceStore.
GREEN: se agregó el store al cableado async; el contexto excluye la ruta legacy, rechaza PUSH y el flujo integrado valida aceptación, worker, fencing, recibos tardíos y cupos contra PostgreSQL.
Verificado: 3.081 pruebas del reactor (0 fallos, 0 errores, 1 omitida), Payments Infra 240/240, arquitectura/topología 15/15 y migraciones.
No ejecutado: broker Rabbit real, outbox real, Pey real ni alarma B12 tras crash; se documentan como integración posterior.
```
