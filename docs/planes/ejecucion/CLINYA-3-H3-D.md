# CLINYA-3 H3 — Frente D (Automation)

## 1. Qué hice, por archivo

- `clinerya-automation-domain/.../PaymentEventService.java`: consume `queued` en inbox, verifica `AWAITING_PAYMENT` e intent/intento activo, persiste fase y deadline, y encola «Estamos generando tu QR de anticipo…». `issued`, `failed` y `suspended` avanzan la fase terminal para cancelar progreso pendiente. QR con menos de 2 minutos de vigencia o sin fecha se suprime.
- `clinerya-automation-domain/.../PaymentProgressPort.java`, `PaymentProgressPhase.java`, `HandlePaymentEventsUseCase.java`: contrato de persistencia por `(intentId, attemptNumber)` e incorporación de `onQueued`.
- `clinerya-automation-domain/.../PatientNotification.java`, `QueuedMessage.java`, `OutboundDispatchRepositoryPort.java`, `PaymentEventAlertsPort.java`: metadatos idempotentes y deadline del progreso, guard de envío y alerta operativa.
- `clinerya-automation-domain/.../OutboundDispatcher.java`: revalida fase/caducidad antes de cada envío (también aplica a cada reintento), falla progreso caduco, alerta una vez si falta plantilla aprobada y suprime QR sin margen. Telegram continúa por el emisor existente; el fallback de imagen a texto dentro de ventana queda intacto.
- `clinerya-automation-infra/.../PaymentEventListeners.java`, `TransactionalPaymentEvents.java`, `AutomationConfig.java`: listener queued con la fábrica de eventos existente, transacción de inbox/solicitud/cola y beans de fase/alertas.
- `clinerya-automation-infra/.../JdbcPaymentProgress.java`, `JdbcOutboundMessageQueue.java`, `JdbcOutboundDispatchRepository.java`: fase durable y columnas para intent, intento, deadline y tipo de progreso; el guard mantiene lock de fase mientras se envía.
- `clinerya-automation-infra/.../LoggingPaymentEventAlerts.java`: alerta operativa estructurada, sin PII.
- `clinerya-app/src/main/resources/db/migration/V20261215_1420__automation_payment_progress.sql`: migración aditiva de estado por intento y metadatos de cola.
- Pruebas: `PaymentEventConsumersTest` cubre queued, fase terminal y evento fuera de orden; `OutboundDispatcherTest` cubre el guard antes del envío. `PaymentEventListenersTest` ya traía la expectativa queued en el worktree al iniciar y se conservó.

## 2. Pruebas: ROJO → VERDE

- ROJO del listener: `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-automation/clinerya-automation-infra -am -Djacoco.skip=true -Dtest=PaymentEventListenersTest -Dsurefire.failIfNoSpecifiedTests=false`. Falló la aserción `everyListenerReadsItsOwnQueueWithTheDomainEventContainerFactory`: faltaba `automation.payment.codi.queued` entre las colas anotadas; las otras 2 pruebas pasaron.
- ROJO de fase: durante el primer ciclo enfocado, las nuevas pruebas expusieron que `issued` no cerraba la fase y que el `queued` tardío se encolaba. Corregido con avance terminal posterior al CAS.
- VERDE enfocado: `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-automation/clinerya-automation-infra -am -Djacoco.skip=true -Dtest=PaymentEventListenersTest,PaymentEventConsumersTest,OutboundDispatcherTest -Dsurefire.failIfNoSpecifiedTests=false` — 55 pruebas, 0 fallos.
- VERDE módulos completos: `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-automation/clinerya-automation-domain,clinerya-automation/clinerya-automation-infra -am -Djacoco.skip=true -Dmaven.test.failure.ignore=true` — 516 domain + 173 infra, ambos módulos SUCCESS y 0 fallos.
- `python3 tools/migrations/check_migrations.py` — `Migraciones OK (101 archivos, 0 nuevos)`; sin `--base-ref`, valida nombres/duplicados de la versión actual.
- Temporal PostgreSQL: `/home/julio_jcode/Documentos/Clinerya-wt/_briefs/mkdb.sh h3d_automation_progress "$PWD"` no pudo iniciar porque el contenedor `clinerya-impl-postgres-1` estaba detenido. No se inició ni tocó ningún contenedor.

## 3. Lo no ejecutado y por qué

- No ejecuté E2E `tools/e2e/pey_payment_flow_e2e.py`: requiere stack y servicios locales; el contenedor PostgreSQL de pruebas indicado está detenido. No se llamó a APIs reales.
- No ejecuté una IT contra PostgreSQL ni apliqué la migración en BD; `mkdb.sh` falló por el contenedor detenido.
- VERDE arquitectura/topología: `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-app -am -Djacoco.skip=true -Dtest='*ArchTest,DomainEventTopologyTest' -Dsurefire.failIfNoSpecifiedTests=false` — 15 pruebas, 0 fallos; BUILD SUCCESS.
- La prueba SQL de revalidación se cubrió con dobles; el guard relacional aún requiere validación tras aplicar la migración en la BD temporal.

## 4. Pedidos a otros frentes / decisiones del supervisor

- Mantener registrado como pendiente el CAS H2 sobre `AppointmentRequest` al renovar el hold; no forma parte de D ni de este cambio.
- Confirmar que la plantilla aprobada de WhatsApp para mensajes CoDi transporta contenido utilizable del QR fuera de ventana. Sin plantilla, D falla el mensaje y emite alerta una vez; nunca manda texto libre.
- Repetir aplicación de migraciones y suites de Automation en un contenedor PostgreSQL disponible antes de fusionar.

## 5. Mensaje de commit propuesto

`CLINYA-3 D: persiste y despacha el progreso de emisión CoDi`

RED: el listener queued no tenía método anotado y la fase no impedía que un evento queued tardío generara otro mensaje. GREEN: listener y fase durable por intento; el despacho valida terminalidad y caducidad antes de enviar.

No ejecutados: IT PostgreSQL y E2E porque el contenedor de pruebas estaba detenido.

## D2 — Seguimiento de ITs con PostgreSQL real

- Se creó la base temporal `h3d_d2` con `mkdb.sh` y las migraciones de este worktree; los cuatro ITs de `clinerya-automation-infra` se ejecutaron en esa base: `JdbcAgentCredentialsIT` (2), `JdbcChannelSettingsIT` (1), `JdbcOutboundImageIT` (5) y `JdbcPaymentProgressIT` (4), todos sin fallos ni errores.
- ROJO de `JdbcPaymentProgressIT`: tras `QUEUED → ISSUED`, el aviso seguía `PENDING`. `JdbcPaymentProgress.advance` ahora cancela de forma durable los avisos queued pendientes cuando adopta una fase posterior, conservando el guard de fase y evitando que una fila obsoleta bloquee mensajes siguientes.
- ITs añadidos: fase monótona por intento, replay queued después de issued, aislamiento por attempt, carrera concurrente queued/issued, deadline vencido, metadatos de referencia y cancelación de la fila pendiente.
- Verificación final: domain 516 y infra 173 pruebas, ambas suites `SUCCESS`; arquitectura/topología `BUILD SUCCESS`; `python3 -m py_compile tools/e2e/pey_payment_flow_e2e.py` y `python3 tools/migrations/check_migrations.py` pasaron. El E2E no se ejecutó contra el stack.
- JaCoCo de líneas en la corrida enfocada: `JdbcPaymentProgress` 100%, `JdbcOutboundMessageQueue` 90.9%, `JdbcOutboundDispatchRepository` 83.3%; instrucciones de `JdbcPaymentProgress` 98.6%.
- El detalle de comandos, resultados y commit propuesto está en `CLINYA-3-H3-D2.md`. La base temporal se elimina al cierre de D2.
