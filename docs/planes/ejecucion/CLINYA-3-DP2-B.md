# CLINYA-3 DP2 — Frente B: API y acciones

## 1. Qué hice, por archivo

- `clinerya-payments-domain/.../DigitalPaymentActionPolicy.java`: política pura para intent `ISSUED`, QR con más de 2 min de vigencia, pago, permiso, importe confirmado, máximo configurable de 3 acciones por hora y separación mínima configurable de 2 min.
- `.../DigitalPaymentActionsService.java` y `DigitalPaymentActionException.java`: `requestResend` bloquea y reevalúa `ResendFactsPort` dentro de `Atomic`; valida llave y nota; aplica idempotencia por hash de cuerpo; inserta `REQUESTED`; publica solo IDs y caducidad UTC con eventId determinista `UUID.nameUUIDFromBytes("resend:"+actionId)`. El QR nunca entra al evento. `actionStatus` valida clínica e intent.
- `.../DigitalPaymentsQueryService.java`: `RESEND_QR` usa la política para `allowedActions`; mantiene las demás acciones con `NOT_AVAILABLE_YET`. Agregué límites configurables y ajusté su prueba de lectura.
- `clinerya-payments-infra/.../DigitalPaymentsController.java`: `POST /{intentId}/actions/resend-qr`, `GET /{intentId}/actions/{actionId}`, validación de `Idempotency-Key`, respuesta 202 y mapeo de 400/403/404/409/429 con `Retry-After` en 429.
- `.../StaffActionProcessedListener.java`: consume la cola de resultados; `ENQUEUED` cierra como `COMPLETED`, otros outcomes como `REJECTED`; delega el cambio idempotente acotado por clínica/action al store dentro de `Atomic`.
- `.../DigitalPaymentsConfig.java` y `DigitalPaymentsProperties.java`: cableado de query, servicio y listener; límites `resend-max-per-hour` y `resend-minimum-interval-minutes` (3 y 2 por defecto).
- Pruebas nuevas: `DigitalPaymentActionPolicyTest`, `DigitalPaymentActionsServiceTest`, `DigitalPaymentsActionsControllerTest`, `StaffActionProcessedListenerTest`; amplié `DigitalPaymentsConfigTest`, `DigitalPaymentsPropertiesTest`, `DigitalPaymentsWiringTest` y `DigitalPaymentsQueryServiceTest`.

## 2. Pruebas: ROJO → VERDE

- **ROJO inicial:** `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-payments/clinerya-payments-domain -am -Djacoco.skip=true -Dtest=DigitalPaymentActionPolicyTest,DigitalPaymentActionsServiceTest -Dsurefire.failIfNoSpecifiedTests=false` falló en `testCompile` porque aún no existían `DigitalPaymentActionPolicy` y `DigitalPaymentActionsService` (2 errores de símbolo, causa esperada).
- **VERDE focal con cobertura:** `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-payments/clinerya-payments-infra -am -Dtest=DigitalPaymentActionPolicyTest,DigitalPaymentActionsServiceTest,DigitalPaymentsQueryServiceTest,DigitalPaymentsActionsControllerTest,DigitalPaymentsControllerTest,StaffActionProcessedListenerTest,DigitalPaymentsConfigTest,DigitalPaymentsPropertiesTest,DigitalPaymentsWiringTest -Dsurefire.failIfNoSpecifiedTests=false` terminó `BUILD SUCCESS`. JaCoCo: policy 94.1%; servicio 86.4%; excepción 100%; query 90.5%; controller 92.7%; listener 100%; config 100%; properties 100%. Total ponderado de esas clases: **199/217 líneas = 91.7%**.
- **VERDE módulos completos:** `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-payments/clinerya-payments-infra -am -Djacoco.skip=true` terminó `BUILD SUCCESS`: **260 pruebas, 0 fallos, 0 errores, 0 omitidas**.
- **VERDE arquitectura/topología:** `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-app -am -Djacoco.skip=true -Dtest='*ArchTest,DomainEventTopologyTest' -Dsurefire.failIfNoSpecifiedTests=false` terminó `BUILD SUCCESS`: **15 pruebas, 0 fallos**; incluye `PermissionEnforcementArchTest`.
- **VERDE tras ajuste final de reintento:** `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-payments/clinerya-payments-infra -am -Djacoco.skip=true -Dtest=DigitalPaymentActionsServiceTest,DigitalPaymentsActionsControllerTest,StaffActionProcessedListenerTest -Dsurefire.failIfNoSpecifiedTests=false` terminó `BUILD SUCCESS` (7 pruebas). Luego repetí módulos completos sobre ese mismo código final: 260/0/0/0, `BUILD SUCCESS`.
- `git diff --check`: sin errores.

## 3. No ejecutado

- No creé una base `dp2b_`: §4 del contrato B especifica trabajo **sin BD** y dobles en memoria. No ejecuté IT de PostgreSQL ni scripts de migración (son del frente A).
- No ejecuté frontend/TypeScript ni pruebas de Automation; pertenecen a C y D. No llamé APIs externas.
- El primer ROJO fue de compilación por ausencia de policy/servicio; las pruebas de controller/listener se agregaron después de esas implementaciones y quedaron cubiertas por las corridas VERDE. No afirmo un ROJO previo independiente para esos adaptadores.

## 4. Pedidos a otros frentes / decisiones del supervisor

- **A:** confirmar que `DigitalPaymentsPersistenceConfig` provee `PaymentStaffActionStore` y `ResendFactsPort` al arrancar junto con esta configuración, y que `JdbcDigitalPaymentsReader` añade entradas `ACTION` a la línea de tiempo, como exige el contrato. El cableado B depende de esos beans.
- **D:** consumir `payment.codi.resend.requested`, deduplicar por `eventId` y publicar `payment.staff_action.processed` con los outcomes exactos del contrato; el listener B ya queda en la cola correspondiente.
- **Supervisor:** ante cuota de 3/h, `Retry-After` se fija conservadoramente a 3600 s porque el puerto actual solo expone el conteo y la última acción, no la más antigua del intervalo. Si solo se alcanza la separación de 2 min, el servicio devuelve los segundos exactos que faltan. Si se requiere un tiempo preciso para liberar cuota horaria, habría que ampliar el puerto de persistencia de A.

## 5. Mensaje de commit propuesto

`CLINYA-3 B: agrega API para reenviar el QR vigente`

RED: las pruebas iniciales no compilaban por ausencia de policy y servicio. GREEN: 260 pruebas del reactor de Payments y 15 de arquitectura/topología pasan; cobertura de línea de las clases principales nuevas: 91.7%. No ejecutados: IT/migraciones con BD y pruebas de Automation/frontend, fuera del alcance B.
