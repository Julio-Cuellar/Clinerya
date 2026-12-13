# Informe de ejecución — CLINYA-76 B10/M4

## 1. Tareas completadas

- M4: `TicketSource` (`MANUAL`/`PEY`), `source_ref`, índice único parcial PEY y restricciones para sesión/empleado; `patient_id` permanece NOT NULL. Se añadió `CODI` a `PaymentMethod` y al contrato DTO que usa ese enum. El mapper copia `source/source_ref`.
- B10: puerto de entrada `RegisterPeyTicketUseCase.registerPeyTicket(UUID intentId, UUID clinicId, long amountCents, UUID cashBankAccountId)`, servicio de sistema idempotente y transaccional, y puerto Cash-owned `PeyTicketPatientLookupPort.findPatientIdByIntentId(UUID intentId, UUID clinicId)`. Incluye pruebas con mocks como adaptadores de prueba.
- El ticket PEY no requiere caja abierta ni empleado, conserva el paciente leído por `intentId`, almacena el monto en pesos con escala 2 solo en este límite, registra `fullyPaid=false` y emite `payment.registered` con línea `CODI` asociada a `cashBankAccountId`.
- El cierre existente agrega exclusivamente líneas `CASH`; se añadió aserción explícita de que el agregado no consulta `CODI`. Las ventas por rango siguen consultando tickets sin filtrar su origen, por lo que incluyen PEY.
- Migración: `V20261212_1200__cash_pey_source.sql`, script de esquema `tools/migrations/cash_pey_source_schema_test.sh`.
- Commit: no creado. `git add` no pudo escribir `.git/worktrees/CLINYA-76-b10-cash-pey/index.lock` porque el área de metadatos de Git está en solo lectura; los cambios quedan sin stage para que el orquestador los incluya en el commit de la tarea.

## 2. Pruebas

- RED: `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o -q test -pl clinerya-cash/clinerya-cash-domain -am -Dtest=PeyTicketRegistrationServiceTest -Dsurefire.failIfNoSpecifiedTests=false` — compilación de pruebas fallida como se esperaba, porque aún no existían `TicketSource`, `PeyTicketPatientLookupPort` ni `PeyTicketRegistrationService`.
- GREEN: `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o -q test -pl clinerya-cash/clinerya-cash-domain,clinerya-cash/clinerya-cash-infra -am -Dtest=PeyTicketRegistrationServiceTest,CashDomainConfigTest,SqlCashRepositoriesTest -Dsurefire.failIfNoSpecifiedTests=false -DargLine=-javaagent:/home/julio_jcode/.m2/repository/net/bytebuddy/byte-buddy-agent/1.17.8/byte-buddy-agent-1.17.8.jar` — 14 pruebas, 0 fallos, 0 errores, 0 omitidas.
- Compilación de módulos: `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o -q test -pl clinerya-cash/clinerya-cash-domain,clinerya-cash/clinerya-cash-infra -am -DskipTests` — terminó correctamente, incluyendo compilación de pruebas.
- Migraciones: `python3 tools/migrations/check_migrations.py` — terminó correctamente (`Migraciones OK`, 83 archivos detectados, 0 nuevos). El checker calcula los cambios con Git y no ve el archivo SQL no rastreado porque no fue posible stagearlo; el nombre/versión de la nueva migración se revisó manualmente.
- Estimación de cobertura del código nuevo: aproximadamente 85% de las ramas principales de `PeyTicketRegistrationService` por casos de éxito, replay, monto inválido y paciente faltante; no hay medición JaCoCo y no se afirma cobertura instrumentada.

## 3. No ejecutado / límites

- No corrí el script SQL de migración: este entorno no tiene `psql` ni `createdb`, por lo que no hay cliente PostgreSQL para crear la base temporal. No se declara validación contra PostgreSQL.
- No ejecuté IT-07 contra Accounting con outbox/broker ni una prueba de concurrencia con base real. Las verificaciones realizadas son pruebas unitarias y compilación.
- El primer intento amplio de `mvn -am` no pudo inicializar Mockito en el proceso de pruebas por la restricción de auto-adjunción de Byte Buddy. La ejecución GREEN acotada pasó al suministrar el agente con `-DargLine`.
- No se modificó ningún módulo fuera de Cash, salvo la migración solicitada, el script SQL y este informe. No se leyeron secretos ni se realizaron llamadas reales a Pey.

## 4. Contratos para integración

- Pagos llama a `RegisterPeyTicketUseCase.registerPeyTicket(intentId, clinicId, amountCents, cashBankAccountId)`. `amountCents` es `long` entero; `cashBankAccountId` es la cuenta CoDi de la clínica.
- Cash proporciona el puerto `PeyTicketPatientLookupPort`, que resuelve el `patientId` por `(intentId, clinicId)` sin lectura cruzada de tablas. El contenedor solo registra el caso de uso cuando se configura una implementación de este puerto; la implementación productiva debe ser aportada/integrada en la composición de módulos.
- Columnas M4: `cash.cash_tickets.source`, `source_ref`, `cash_session_id`, `created_by_staff_id`, y `cash.cash_payment_lines.method`. `source_ref` es único parcial para filas `source='PEY'`.
- El evento mantiene el routing key y esquema existentes `payment.registered` / `PaymentRegisteredEvent`: `cashAmount=0`, `nonCashAmount=amount`, línea `method='CODI'`, `bankAccountId=cashBankAccountId`, `fullyPaid=false`, `cashSessionId=null`.

## 5. Discrepancias / dudas para el orquestador

- I9 prohíbe PII en eventos, pero `PaymentRegisteredEvent` existente incluye `patientId`. Para este evento PEY se envía `patientId=null`; el paciente queda solo en el ticket, donde `patient_id` es NOT NULL. No se cambió el contrato compartido de eventos por estar fuera del alcance de Cash.
- La implementación productiva de `PeyTicketPatientLookupPort` aún debe conectarse en la integración de módulos; en esta rama Payments no expone todavía ese adaptador. El puerto de entrada PEY queda disponible una vez que se registre esa implementación.
