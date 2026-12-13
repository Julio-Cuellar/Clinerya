# CLINYA-2 · Pey por clínica · Frente A, F2

## Cambios por archivo

| Archivo | Cambio |
| --- | --- |
| `CodiIssuanceService.java` | Resuelve el cliente con `intent.clinicId()` en la comprobación de cuenta activa. Si falta la API key, usa el CAS a `ISSUE_FAILED` y el evento `payment.codi.failed` con `PEY_ACCOUNT_NOT_CONFIGURED`. La transacción inicial conserva el registro idempotente del comando y del intent. La falta de credenciales se detecta antes del antifraude, de tocar el hold y de emitir. |
| `PaymentJobsService.java` | Consulta con el cliente de la clínica del intent. Difiere expiración, cierre y conciliación de `UNKNOWN` con cargo conocido si falta la API key. Conserva el estado y registra el motivo con el ID del intent. Las consultas inconclusas de Pey conservan sus reglas previas de revisión manual. |
| `ClinicPeyClientProvider.java` | Relee la API key guardada en cada resolución. Actualiza la caché por clínica, reutiliza el cliente si coincide la key y lo descarta si se borra o se invalida. |
| `PeyClientConfiguration.java` | Crea el proveedor con `app.payments.pey.base-url` y los timeouts globales en milisegundos. Retira la lectura de la API key global y el bean `PeyClient`. |
| `HttpPeyClient.java` | Comparte las validaciones de URL y duraciones con el proveedor dentro del paquete para conservar la validación al arrancar. |
| `CodiIssuanceConfig.java` | Inyecta el proveedor en emisión. |
| `PaymentJobsConfig.java` | Inyecta el proveedor en jobs. |
| `CodiIssuanceServiceTest.java` | Verifica la selección por clínica y el fallo limpio cuando la cuenta está activa y falta la API key. Comprueba el estado persistido, el evento y la ausencia de efectos en antifraude, Agenda y Pey. |
| `JobsWorld.java` | Reemplaza la inyección fija por un doble con clientes por clínica. |
| `PaymentJobsServiceTest.java` | Comprueba consultas a dos clínicas, y diferimiento sin llamadas, eventos ni cambios en los intents que carecen de API key. |
| `ClinicPeyClientProviderTest.java` | Usa `HttpServer` local para verificar las cabeceras de dos clínicas y la rotación sin reinicio. Cubre reutilización e invalidación, ausencia o borrado de la API key con cero llamadas y ausencia de claves en las salidas capturadas y en la excepción. |
| `CodiIssuanceConfigTest.java` | Prueba el cableado de emisión con un proveedor doble. |
| `PaymentJobsWiringTest.java` | Prueba el cableado de jobs con un proveedor doble y el fallo de arranque sin proveedor cuando están habilitados. |
| `CodiIssuanceFlowIT.java` | Inyecta un proveedor de prueba que devuelve el cliente de la clínica del flujo. |
| `PaymentJobsFlowIT.java` | Inyecta un proveedor de prueba que devuelve el cliente de la clínica consultada por los jobs. |

`JobIntent` y `JdbcPaymentJobsStore` ya incluían `clinicId` en los candidatos de ambas consultas. El motivo de cuenta sin configurar ya se publicaba como fallo y seguía el camino genérico de Automation para un intento fallido.

## Pruebas y evidencia

### ROJO

```bash
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m
mvn -o test -pl clinerya-payments/clinerya-payments-infra -am -Djacoco.skip=true -Dtest=ClinicPeyClientProviderTest -Dsurefire.failIfNoSpecifiedTests=false
mvn -o test -pl clinerya-payments/clinerya-payments-domain -am -Djacoco.skip=true -Dtest=CodiIssuanceServiceTest,PaymentJobsServiceTest -Dsurefire.failIfNoSpecifiedTests=false
```

- Infraestructura ejecutó 4 pruebas, con 1 fallo, 2 errores y 0 omitidas. Los tres casos con URL configurada fallaron porque el contexto todavía carecía del bean `PeyClientProvider`.
- Dominio falló en `testCompile` con 3 errores de tipo. Los constructores de emisión y jobs exigían `PeyClient` y las pruebas nuevas les pasaban `PeyClientProvider`.

### VERDE focalizado

```bash
mvn -o test -pl clinerya-payments/clinerya-payments-infra -am -Djacoco.skip=true -Dtest=ClinicPeyClientProviderTest,CodiIssuanceServiceTest,PaymentJobsServiceTest,CodiIssuanceConfigTest,PaymentJobsWiringTest,PaymentJobsConfigTest -Dsurefire.failIfNoSpecifiedTests=false
```

- El primer intento encontró una aserción que leía el estado inicial de la fila del doble de emisión. Se corrigió para leer el estado persistido por CAS.
- Al repetir, `BUILD SUCCESS`, con 91 pruebas de dominio y 21 de infraestructura, 0 fallos, 0 errores y 0 omitidas. Se observaron los avisos de diferimiento de jobs, con el ID del intent y el motivo genérico.

### Suite completa y cobertura

```bash
mvn -o test -pl clinerya-payments/clinerya-payments-infra -am -Djacoco.skip=true "-DargLine=-javaagent:/home/julio_jcode/.m2/repository/org/jacoco/org.jacoco.agent/0.8.12/org.jacoco.agent-0.8.12-runtime.jar=destfile=/tmp/pca-f2-82417.exec,includes=com.jclinical.payments.*"
```

- `BUILD SUCCESS` después de ajustar las firmas y la documentación. Payments ejecutó **398 pruebas de dominio** y **206 de infraestructura**, con 0 fallos, 0 errores y 0 omitidas. El reactor informó una prueba omitida en la dependencia Agenda.
- JaCoCo 0.8.12 local cubrió **42 de 42 líneas ejecutables nuevas o modificadas (100 %)**. Se cruzó la cobertura de instrucciones por línea con las líneas añadidas del diff y el archivo nuevo del proveedor. En el proveedor se ejecutaron sus 23 líneas instrumentadas.

### PostgreSQL local

Se creó `pca_f2_82417` en el PostgreSQL de pruebas y se aplicaron las 93 migraciones en el orden de `ls -1 clinerya-app/src/main/resources/db/migration/*.sql | sort -V`. Cada archivo se ejecutó con `docker exec -i clinerya-impl-postgres-1 psql -U postgres -d pca_f2_82417 -v ON_ERROR_STOP=1 < "$sql"`. Se configuraron `PAYMENTS_IT_JDBC_URL=jdbc:postgresql://localhost:55432/pca_f2_82417`, `PAYMENTS_IT_JDBC_USER=postgres` y la contraseña de pruebas del brief.

```bash
python3 tools/migrations/check_migrations.py
mvn -o test -pl clinerya-payments/clinerya-payments-infra -am -Djacoco.skip=true -Dtest=DepositPolicyAndAccountIT,JdbcClinicPeyCredentialsRepositoryIT,JdbcIssuanceStoreIT,JdbcPaymentQrReaderIT,JdbcPeyWebhookInboxIT,PaymentCasesIT,PaymentWebhookPipelineIT,CodiIssuanceFlowIT,JdbcPaymentJobsStoreIT,PaymentJobsFlowIT -Dsurefire.failIfNoSpecifiedTests=false
```

- El validador informó `Migraciones OK (93 archivos, 0 nuevos).`
- La corrida conjunta ejecutó 85 pruebas. Pasaron 60. Las otras 25 fallaron durante la preparación de `JdbcIssuanceStoreIT`, `JdbcPaymentQrReaderIT` y `CodiIssuanceFlowIT`: la limpieza de intents encontró transacciones de otras clases por `payment_transactions_intent_id_fkey`.
- Tras limpiar los datos de Payments en la base temporal, las 25 pruebas afectadas pasaron con 0 fallos, 0 errores y 0 omitidas. Quedaron verificados los 85 casos de integración entre las dos corridas.

```bash
docker exec -i clinerya-impl-postgres-1 psql -U postgres -d pca_f2_82417 -v ON_ERROR_STOP=1 -c 'TRUNCATE TABLE payments.payment_intents CASCADE'
mvn -o test -pl clinerya-payments/clinerya-payments-infra -am -Djacoco.skip=true -Dtest=JdbcIssuanceStoreIT,JdbcPaymentQrReaderIT,CodiIssuanceFlowIT -Dsurefire.failIfNoSpecifiedTests=false
docker exec -i clinerya-impl-postgres-1 psql -U postgres -d postgres -v ON_ERROR_STOP=1 -c 'DROP DATABASE pca_f2_82417'
docker exec -i clinerya-impl-postgres-1 psql -U postgres -d postgres -v ON_ERROR_STOP=1 -Atc "SELECT count(*) FROM pg_database WHERE datname = 'pca_f2_82417'"
```

PostgreSQL confirmó `DROP DATABASE` y la comprobación devolvió `0`.

### Arquitectura y topología

```bash
mvn -o test -pl clinerya-app -am -Djacoco.skip=true -Dtest='*ArchTest,DomainEventTopologyTest' -Dsurefire.failIfNoSpecifiedTests=false
```

`BUILD SUCCESS`. Pasaron 15 pruebas con 0 fallos, 0 errores y 0 omitidas. `PaymentsIsolationArchTest` aportó 6 casos y `DomainEventTopologyTest` aportó 3.

## Lo no ejecutado

- Las llamadas reales a Pey, los cobros y el despliegue quedan fuera de F2. Las llamadas HTTP de la fase usaron un servidor local o dobles.
- El E2E de dos clínicas del stack corresponde a F6. Las pruebas de esquema aisladas de fases anteriores quedaron fuera de esta corrida porque F2 carece de cambios SQL. Las 93 migraciones sí se aplicaron en PostgreSQL antes de los IT.

## Pedidos a otros frentes

- Frente B, F4. Invocar `PeyClientProvider.invalidate(clinicId)` después de confirmar la escritura que reemplaza o borra la API key, según el contrato del puerto. Cada resolución relee el almacenamiento, incluso si el cambio se guardó desde otra instancia.
- Frente C, F6. Configurar la URL de Pey simulado y guardar las claves de prueba por clínica antes de emitir o consultar. Retirar la variable de API key global del stack de pruebas al integrarlo.

## Mensaje de commit propuesto

```text
CLINYA-2 Pey por clinica F2: resuelve el cliente de salida por clínica

Emite y consulta con la API key del intent. Relee las credenciales al
resolver el cliente y actualiza la caché al rotar o borrar una clave.
Sin credenciales, la emisión falla antes de antifraude y Agenda, y las
consultas de los jobs se difieren sin mover el intent.

RED: faltaba el bean proveedor y los constructores aún exigían un cliente fijo.
GREEN: 604 pruebas de Payments, 85 IT de PostgreSQL en dos corridas tras
aislar los datos de las clases afectadas y 15 pruebas de arquitectura y
topología. JaCoCo ejecutó 42 de 42 líneas ejecutables del cambio.

Quedaron fuera las llamadas reales a Pey, el E2E de F6, el despliegue y
los scripts de esquema aislados de fases anteriores. Las 93 migraciones
se aplicaron en la base temporal de pruebas, que ya fue eliminada.
```
