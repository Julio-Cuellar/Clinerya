# CLINYA-3 H3 — Frente D2 (ITs con PostgreSQL real)

## 1. Qué hice, por archivo

- `clinerya-automation/clinerya-automation-infra/src/test/java/com/jclinical/automation/infra/adapters/out/persistence/JdbcPaymentProgressIT.java`: añade ITs con PostgreSQL para fase monótona por `(intentId, attemptNumber)`, `issued` seguido de `queued`, aislamiento entre intentos, competencia concurrente de replay y `issued`, expiración, metadatos de la cola y cancelación del progreso pendiente.
- `clinerya-automation/clinerya-automation-infra/src/main/java/com/jclinical/automation/infra/adapters/out/persistence/JdbcPaymentProgress.java`: al adoptar una fase posterior a `QUEUED`, o confirmar idempotentemente esa fase, marca como `FAILED` los avisos queued aún `PENDING`, fija un código interno estable y elimina una posible imagen; así no bloquean mensajes posteriores al mismo teléfono.
- `tools/e2e/pey_payment_flow_e2e.py`: actualiza el texto del recorrido feliz para incluir `payment.codi.queued` y «Estamos generando tu QR de anticipo…».
- `tools/e2e/README.md`: actualiza únicamente el recorrido del escenario A para describir el aviso de progreso.

## 2. Pruebas: ROJO → VERDE

- ROJO real en PostgreSQL: `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m AUTOMATION_IT_JDBC_URL=jdbc:postgresql://localhost:55432/h3d_d2 AUTOMATION_IT_JDBC_USER=postgres AUTOMATION_IT_JDBC_PASSWORD=root; mvn -o test -pl clinerya-automation/clinerya-automation-infra -am -Djacoco.skip=true -Dtest=JdbcPaymentProgressIT -Dsurefire.failIfNoSpecifiedTests=false` — 3 pruebas, 1 fallo: la fila de progreso queued seguía `PENDING` al adoptar `ISSUED`.
- VERDE enfocado (con medición JaCoCo): `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m AUTOMATION_IT_JDBC_URL=jdbc:postgresql://localhost:55432/h3d_d2 AUTOMATION_IT_JDBC_USER=postgres AUTOMATION_IT_JDBC_PASSWORD=root; mvn -o test -pl clinerya-automation/clinerya-automation-infra -am -Dtest=JdbcPaymentProgressIT,JdbcOutboundImageIT -Dsurefire.failIfNoSpecifiedTests=false` — 9 pruebas, 0 fallos.
- VERDE módulos completos: `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m AUTOMATION_IT_JDBC_URL=jdbc:postgresql://localhost:55432/h3d_d2 AUTOMATION_IT_JDBC_USER=postgres AUTOMATION_IT_JDBC_PASSWORD=root; mvn -o test -pl clinerya-automation/clinerya-automation-domain,clinerya-automation/clinerya-automation-infra -am -Djacoco.skip=true -Dmaven.test.failure.ignore=true` — domain 516 pruebas y infra 173 pruebas; ambos módulos `SUCCESS`, 0 fallos/errores. Los cuatro ITs ejecutados fueron `JdbcAgentCredentialsIT` (2), `JdbcChannelSettingsIT` (1), `JdbcOutboundImageIT` (5) y `JdbcPaymentProgressIT` (4), todos 0 fallos/errores.
- Cobertura JaCoCo de líneas (corrida enfocada con agente habilitado): `JdbcPaymentProgress` 15/15 (100%); `JdbcOutboundMessageQueue` 20/22 (90.9%); `JdbcOutboundDispatchRepository` 35/42 (83.3%). Cobertura de instrucciones: `JdbcPaymentProgress` 139/141 (98.6%). Todos superan 80% de líneas.
- Arquitectura/topología: `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-app -am -Djacoco.skip=true -Dtest='*ArchTest,DomainEventTopologyTest' -Dsurefire.failIfNoSpecifiedTests=false` — `BUILD SUCCESS`.
- E2E: `python3 -m py_compile tools/e2e/pey_payment_flow_e2e.py` — salida 0.
- Migraciones: `python3 tools/migrations/check_migrations.py` — `Migraciones OK (101 archivos, 0 nuevos)`.

## 3. Lo no ejecutado y por qué

- No ejecuté el flujo E2E contra el stack; solo compilé el script, según el alcance D2.
- No se modificaron ni volvieron a aplicar migraciones; la base temporal se creó al inicio con el esquema completo del worktree.

## 4. Pedidos a otros frentes / decisiones del supervisor

- Sin pedidos a A, B o C. La expiración y el guard del dispatcher quedan verificados con la base temporal y la prueba de dominio ya existente.
- El test de competencia confirma el avance CAS en PostgreSQL; el envío real continúa fuera del alcance del IT y debe quedar cubierto por el guard justo antes del canal.

## 5. Mensaje de commit propuesto

`CLINYA-3 D2: verifica y cancela el progreso de pago con PostgreSQL`

RED: la IT confirmó que un aviso queued seguía pendiente tras adoptar `ISSUED`. GREEN: el cambio marca el progreso pendiente como fallido y los ITs de Automation pasan con PostgreSQL real.

No ejecutado: E2E contra el stack, por alcance explícito de D2.
