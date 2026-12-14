# CLINYA-3 DP — Frente B: API y servicios

## 1. Cambios

- `DigitalPaymentsQueryService`: exige permiso antes de consultar, delega lista y resumen, aplica ventana predeterminada de 30 días con `Clock` UTC, combina el timeline de lectura con mensajes del puerto y ordena por instante ascendente. Un detalle sin resultado se traduce a no encontrado. `messagesAvailable` es `false` únicamente si se inyectó la instancia centinela `PaymentMessageLogPort.NONE`; con cualquier implementación real es `true`, incluso si no hay mensajes. Todas las acciones devuelven `enabled=false` y `NOT_AVAILABLE_YET`.
- `PaymentFailureCauses`: traduce a español causas de Pey y `failure_reason` conocidos del módulo payments; las causas desconocidas usan un texto seguro genérico. En el detalle, un `failure_reason` presente prevalece sin añadir un HTTP ajeno; si es `null`, usa la última evidencia y su estado HTTP.
- `DigitalPaymentNotFoundException`: señal de dominio de detalle ausente, incluida la intención de otra clínica, que el controlador convierte a 404.
- `DigitalPaymentsController`: expone lista, resumen y detalle; valida los filtros y los estados separados por coma, pagina con tamaño 1..100 y convierte permisos/no encontrado a 403/404. Pruebas MockMvc standalone.
- `DigitalPaymentsConfig` y `DigitalPaymentsProperties`: activación opcional con `app.payments.digital.enabled` (por defecto `true`). El servicio se registra solo cuando existen `DigitalPaymentsReadPort` y permisos. `PaymentMessageLogPort` es opcional y cae al centinela `NONE`; así el arranque no depende de los beans que aportan A y D. La API puede activarse cuando A registre el reader; los mensajes se habilitan cuando D registre su adaptador.
- `DigitalPaymentsPermissionAdapter`: conecta `VIEW_ACCOUNTING` y `MANAGE_ACCOUNTING` siguiendo el patrón del adaptador de permisos de Pey.
- Pruebas nuevas: `DigitalPaymentsQueryServiceTest`, `PaymentFailureCausesTest`, `DigitalPaymentsControllerTest`, `DigitalPaymentsConfigTest`, `DigitalPaymentsPropertiesTest` y `DigitalPaymentsPermissionAdapterTest`, con dobles en memoria.

## 2. Pruebas y cobertura

**ROJO:** antes de implementar, la prueba dirigida falló al compilar porque no existían `DigitalPaymentsQueryService` y `DigitalPaymentsController`. Tras añadir las clases, las pruebas detectaron que se adjuntaba HTTP a un motivo de negocio y que faltaban motivos reales de fraude, conciliación y webhook. Ambos fallos se reprodujeron antes del ajuste final.

**VERDE:**

- `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-payments/clinerya-payments-domain -am -Djacoco.skip=true -Dtest='DigitalPaymentsQueryServiceTest,PaymentFailureCausesTest' -Dsurefire.failIfNoSpecifiedTests=false` — BUILD SUCCESS, 6 pruebas, 0 fallos.
- `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-app,clinerya-payments/clinerya-payments-infra -am -Dtest='DigitalPaymentsControllerTest,DigitalPaymentsQueryServiceTest,PaymentFailureCausesTest,DigitalPaymentsConfigTest,DigitalPaymentsPropertiesTest,DigitalPaymentsPermissionAdapterTest' -Dsurefire.failIfNoSpecifiedTests=false` — BUILD SUCCESS; las suites dirigidas ejecutadas en sus módulos pasaron.
- `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-app,clinerya-payments/clinerya-payments-domain,clinerya-payments/clinerya-payments-infra -am -Djacoco.skip=true` — BUILD SUCCESS, suite completa del reactor de 56 módulos.
- `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-app -am -Djacoco.skip=true -Dtest='*ArchTest,DomainEventTopologyTest' -Dsurefire.failIfNoSpecifiedTests=false` — BUILD SUCCESS, 15 pruebas, incluida `PermissionEnforcementArchTest` (2).
- Cobertura JaCoCo, ejecutada con el comando dirigido anterior sin `-Djacoco.skip`: `DigitalPaymentsQueryService` 260/289 instrucciones (90,0 %); `PaymentFailureCauses` 323/323 (100 %); `DigitalPaymentsController` 124/131 (94,7 %); `DigitalPaymentsConfig` 15/15 (100 %); `DigitalPaymentsProperties` 13/13 (100 %); `DigitalPaymentsPermissionAdapter` 34/36 (94,4 %). Cada clase nueva supera 80 %.
- `git diff --check` — limpio.

## 3. No ejecutado

- No se ejecutó una integración con el reader JDBC del frente A ni el puerto de mensajes del frente D: se probaron los contratos con dobles en memoria y esos adaptadores pertenecen a los otros frentes.
- No se usó base de datos ni se validaron migraciones: este frente no añade migraciones ni requiere JDBC.
- No se probaron llamadas externas; no son necesarias para consultas ni para las pruebas standalone.

## 4. Pedidos a otros frentes / decisiones para supervisión

- **A:** registrar el bean `DigitalPaymentsReadPort` para activar el servicio y comprobar que la consulta de detalle devuelve vacío ante intent inexistente o de otra clínica.
- **D:** registrar `PaymentMessageLogPort` cuando esté disponible. Mientras no exista, el servicio informa `messagesAvailable=false`; si D no entrega mensajes para un intento, la respuesta se considera disponible pero sin mensajes.
- Revisar la lista cerrada de `failure_reason` si A/D incorporan nuevos valores; los no mapeados se muestran con texto genérico seguro.

## 5. Mensaje de commit propuesto

**Título:** `CLINYA-3 B: implementar consultas de pagos digitales`

**Cuerpo:**

```text
RED: pruebas de consulta/controlador no compilaban antes de las clases; nuevas aserciones reprodujeron el HTTP adjunto a causas de negocio y causas ausentes.
GREEN: pruebas dirigidas, reactor completo de 56 módulos, pruebas de arquitectura y topología pasaron; cobertura JaCoCo por clase nueva entre 90,0 % y 100 %.
No ejecutado: integración con los adaptadores JDBC de A y D; comprobada con dobles en memoria.
```
