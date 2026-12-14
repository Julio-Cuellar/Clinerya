# CLINYA-3 DP — Informe frente D (Automation)

## 1. Cambios

- `clinerya-app/src/main/resources/db/migration/V20261216_0920__automation_payment_message_kind.sql`: agrega la columna nullable `payment_message_kind` y el CHECK `QR|QR_RESEND|PROGRESS|NOTICE`.
- `PatientNotification.java` y `QueuedMessage.java`: llevan el tipo del mensaje; se conservan constructores anteriores para compatibilidad.
- `PaymentEventService.java`: etiqueta el progreso como `PROGRESS`, el QR como `QR` y los avisos de failed/suspended/confirmación como `NOTICE`; los avisos ahora incluyen `intentId` y `attempt`. Los textos existentes no cambiaron.
- `JdbcOutboundMessageQueue.java` y `JdbcOutboundDispatchRepository.java`: persisten y recuperan el tipo desde la fila de salida.
- `PaymentMessageLogAdapter.java` y `AutomationPaymentMessageLogConfig.java`: publican el puerto de lectura; filtran por clínica e intent, omiten campos personales y convierten los timestamps locales con la zona del `Clock`. Normalizan fallos a los códigos cerrados del contrato.
- Pruebas: se ampliaron `PaymentEventConsumersTest`, `PaymentConfirmedConsumerTest`, `PaymentQrDeliveryTest` y `JdbcOutboundImageIT`; se agregó `PaymentMessageLogAdapterIT`.

## 2. Pruebas

**ROJO inicial — propagación de correlación:**

```sh
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m
mvn -o test -pl clinerya-automation/clinerya-automation-infra -am -Djacoco.skip=true -Dtest='PaymentMessageLogAdapterIT,PaymentEventConsumersTest' -Dsurefire.failIfNoSpecifiedTests=false
```

Resultado: falló por 2 aserciones en `PaymentEventConsumersTest`; los avisos suspended/failed tenían `paymentIntentId=null`.

**VERDE — módulo completo:**

```sh
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m
mvn -o test -pl clinerya-automation/clinerya-automation-infra -am -Djacoco.skip=true
```

Resultado real: BUILD SUCCESS; 516 pruebas de Automation Domain y 173 de Automation Infra, sin fallos.

**VERDE — todas las IT de Automation Infra contra `dpd_verif`:**

```sh
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m
export AUTOMATION_IT_JDBC_URL=jdbc:postgresql://localhost:55432/dpd_verif AUTOMATION_IT_JDBC_USER=postgres AUTOMATION_IT_JDBC_PASSWORD='(credencial temporal del entorno)'
export MESSAGING_IT_JDBC_URL=jdbc:postgresql://localhost:55432/dpd_verif MESSAGING_IT_JDBC_USER=postgres MESSAGING_IT_JDBC_PASSWORD='(credencial temporal del entorno)'
mvn -o test -pl clinerya-automation/clinerya-automation-infra -am -Djacoco.skip=true -Dtest='*IT' -Dsurefire.failIfNoSpecifiedTests=false
```

Resultado final: BUILD SUCCESS; 15/15 IT de Automation Infra en verde. La corrida incluye dos ITs de mensajería y seis pruebas de Rabbit omitidas por requerir broker.

**VERDE — arquitectura y topología común:**

```sh
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m
mvn -o test -pl clinerya-app -am -Djacoco.skip=true -Dtest='*ArchTest,DomainEventTopologyTest' -Dsurefire.failIfNoSpecifiedTests=false
```

Resultado: BUILD SUCCESS, 15 pruebas; `AutomationIsolationArchTest` pasó.

**Migraciones:** `python3 tools/migrations/check_migrations.py` → `Migraciones OK (103 archivos, 0 nuevos)`.

**Cobertura del adaptador nuevo:**

```sh
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m
export AUTOMATION_IT_JDBC_URL=jdbc:postgresql://localhost:55432/dpd_verif AUTOMATION_IT_JDBC_USER=postgres AUTOMATION_IT_JDBC_PASSWORD='(credencial temporal del entorno)'
mvn -o test -pl clinerya-automation/clinerya-automation-infra -am -Dtest='PaymentMessageLogAdapterIT' -Dsurefire.failIfNoSpecifiedTests=false
```

Resultado: BUILD SUCCESS; 2 pruebas. JaCoCo para `PaymentMessageLogAdapter`: 26/26 líneas e instrucciones cubiertas (100 %), 26/30 ramas (86,7 %). La matriz cubre `TEMPLATE_MISSING`, `PROGRESS_EXPIRED`, `QR_EXPIRING`, `CHANNEL_ERROR`, estado sin fallo y `delivery_status=FAILED`.

Durante la ampliación de la matriz, una aserción encontró una comparación de `delivery_status` sensible a mayúsculas; se normalizó la comparación y la IT quedó verde. Una corrida intermedia no conectó porque la base temporal ya se había borrado; se recreó con `mkdb.sh` y la corrida final completa pasó.

## 3. No ejecutado

- No ejecuté APIs externas ni pruebas que requieran Rabbit activo.
- La base temporal `dpd_verif` se eliminó al finalizar.
- No se corrieron pruebas de otros frentes fuera de la verificación común indicada.

## 4. Pedidos a otros frentes / decisiones

- Ningún bloqueo ni pedido de cambio contractual. El supervisor puede integrar esta migración después de `V20261216_0910` según el orden acordado.

## 5. Mensaje de commit propuesto

**Título:** `CLINYA-3 D: correlaciona y clasifica mensajes de pago`

**Cuerpo:**

```text
RED: PaymentEventConsumersTest fallaba en 2 aserciones porque suspended/failed se encolaban sin paymentIntentId.
GREEN: avisos correlacionados y tipos de mensaje persistidos; PaymentMessageLogAdapter limita por clínica y oculta datos personales.
Verificado: módulo Automation, 15 IT de Automation Infra, arquitectura/topología, migraciones y JaCoCo del adaptador (100% líneas; 86,7% ramas).
No ejecutado: pruebas con Rabbit activo ni APIs externas.
```
