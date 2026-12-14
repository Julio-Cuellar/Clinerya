# CLINYA-3 DP2 — Frente D: Automation

## 1. Qué hice

- `HandleStaffPaymentActionsUseCase` y `StaffPaymentActionService`: procesa la acción con inbox por `eventId`, revisa solicitud, horario bloqueado, adopción del intent y emisión vigente; publica outcomes con ID determinista por `actionId` y outcome. No reenvía si la solicitud ya no está esperando, el intent no fue adoptado, no hay QR actual o vence dentro del margen de dos minutos.
- `PaymentQrDelivery` y `PaymentEventService`: extrae el armado de la entrega del QR y lo reutiliza para enviar `QR_RESEND`, manteniendo el formato de QR existente. El payload del QR solo se incluye en el mensaje de salida.
- `PaymentProgressPort` y `JdbcPaymentProgress`: agrega consulta para confirmar que el pago sigue en fase `ISSUED`.
- `StaffPaymentActionListeners`, `AutomationConfig` y `TransactionalPaymentEvents`: registra el listener de `PAYMENT_RESEND_REQUESTED_QUEUE` y maneja el evento dentro de la frontera transaccional existente.
- Pruebas de dominio, adaptador y configuración: cubren outcomes, repetición, ID determinista, caducidad, guards de intent/fase, listener/topología y una IT PostgreSQL que confirma exactamente un `QR_RESEND` tras redelivery.
- `OutboundDispatcherTest`: prueba el vencimiento de la ventana WhatsApp de 24 horas sin plantilla aprobada; el mensaje falla y se emite una alerta única. El dispatcher existente conserva su flujo.
- No se modificaron migraciones ni `PaymentMessageLogAdapter`: el esquema y el tipo `QR_RESEND` ya estaban disponibles.

## 2. Pruebas y TDD

**ROJO:** antes de implementar, ejecuté:

```sh
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m
mvn -o test -pl clinerya-automation/clinerya-automation-domain -am -Djacoco.skip=true -Dtest=StaffPaymentActionServiceTest -Dsurefire.failIfNoSpecifiedTests=false
```

Falló al compilar porque `StaffPaymentActionService` aún no existía, que era el comportamiento esperado antes de implementar el servicio.

**VERDE — pruebas de dominio con JaCoCo:**

```sh
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m
mvn -o test -pl clinerya-automation/clinerya-automation-domain -am -Dtest=StaffPaymentActionServiceTest,PaymentQrDeliveryTest,PaymentEventConsumersTest,OutboundDispatcherTest -Dsurefire.failIfNoSpecifiedTests=false
```

Resultado: BUILD SUCCESS; 82 pruebas seleccionadas. Cobertura JaCoCo: `StaffPaymentActionService` 100% instrucciones y líneas, 80.6% ramas; `PaymentQrDelivery` 97.8% instrucciones, 100% líneas y 85.0% ramas.

**VERDE — adaptadores, configuración e IT PostgreSQL con JaCoCo:**

```sh
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m AUTOMATION_IT_JDBC_URL=jdbc:postgresql://localhost:55432/dp2d_clinya3_f2 AUTOMATION_IT_JDBC_USER=postgres AUTOMATION_IT_JDBC_PASSWORD=root
mvn -o test -pl clinerya-automation/clinerya-automation-infra -am -Dtest=StaffPaymentActionListenersTest,AutomationPaymentTopologyTest,AutomationPaymentConfigTest,StaffPaymentActionServiceIT,JdbcPaymentProgressIT -Dsurefire.failIfNoSpecifiedTests=false
```

Resultado: BUILD SUCCESS; 16 pruebas, incluidas las IT contra la base temporal. Cobertura de lo añadido: `StaffPaymentActionListeners` 100% instrucciones/líneas; el bean `AutomationConfig.automationStaffPaymentActionService` 100% instrucciones; `TransactionalPaymentEvents.handle` 100% instrucciones; `JdbcPaymentProgress.isCurrentIssued` cubierto. La clase preexistente `JdbcPaymentProgress` queda en 98.8% instrucciones, 100% líneas y 78.6% ramas globales; ese total incluye ramas antiguas.

**VERDE — suites completas de Automation, arquitecturas y topología:**

```sh
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m AUTOMATION_IT_JDBC_URL=jdbc:postgresql://localhost:55432/dp2d_clinya3_f2 AUTOMATION_IT_JDBC_USER=postgres AUTOMATION_IT_JDBC_PASSWORD=root
mvn -o test -pl clinerya-automation/clinerya-automation-domain,clinerya-automation/clinerya-automation-infra -am -Djacoco.skip=true
```

Resultado: BUILD SUCCESS, suites completas de ambos módulos.

```sh
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m
mvn -o test -pl clinerya-app -am -Djacoco.skip=true -Dtest='*ArchTest,DomainEventTopologyTest' -Dsurefire.failIfNoSpecifiedTests=false
```

Resultado: BUILD SUCCESS; 15 pruebas, incluidas 4 de `AutomationIsolationArchTest` y 3 de `DomainEventTopologyTest`.

**VERDE — migraciones:** `python3 tools/migrations/check_migrations.py` informó `Migraciones OK (104 archivos, 0 nuevos)`. No se agregó migración.

## 3. No ejecutado

- No se ejecutaron los tests de todos los módulos fuera del comando global requerido (`*ArchTest,DomainEventTopologyTest`); no forman parte de este frente.
- No se probó contra APIs externas ni se enviaron mensajes reales. La integración usó PostgreSQL temporal y dobles locales.
- No se corrió una medición JaCoCo independiente para cada línea de configuración/adaptador; se midieron las suites seleccionadas indicadas arriba y se inspeccionaron las clases añadidas en sus reportes XML.

La base temporal `dp2d_clinya3_f2` se eliminó al terminar.

## 4. Pedidos a otros frentes / decisiones

- Ningún pedido bloqueante a otros frentes. El contrato de respuesta y los tipos de mensaje previstos en el contrato estaban disponibles en este worktree.
- Supervisor: revisar la integración conjunta de los cambios de los cuatro frentes y confirmar que el evento de respuesta se consume conforme a los outcomes documentados en §3 del contrato.

## 5. Mensaje de commit propuesto

**Título:** `CLINYA-3 D: procesar reenvío del QR vigente en Automation`

**Cuerpo:** RED: prueba del servicio fallaba al no existir la implementación. GREEN: 82 pruebas de dominio y 16 pruebas de infra/IT seleccionadas en verde; suites completas de Automation y 15 pruebas de arquitectura/topología en verde. Cobertura de servicio 100% instrucciones/líneas y 80.6% ramas; helper QR 97.8% instrucciones, 100% líneas y 85.0% ramas. No ejecutados: suites globales ajenas al frente y llamadas externas.
