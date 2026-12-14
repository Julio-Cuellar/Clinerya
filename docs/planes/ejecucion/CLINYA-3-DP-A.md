# CLINYA-3 DP — Frente A: Persistencia y evidencia

## 1. Cambios por archivo

- `clinerya-app/src/main/resources/db/migration/V20261216_0900__payments_digital_payments_audit.sql`: crea `payments.pey_call_evidence` con los campos acotados del contrato y sus índices; crea `payments.payment_intent_status_log`, captura inserts/cambios reales de estado y hace backfill idempotente; añade los dos índices de consulta clínica. No modifica `expires_at`. La retención prevista de cinco años queda documentada; no se agregó un job de depuración.
- `tools/migrations/payments_digital_payments_schema_test.sh`: verifica columnas/bitácora, backfill y que un update sin cambio de estado no añade filas.
- `clinerya-payments/clinerya-payments-infra/src/main/java/com/jclinical/payments/infra/pey/PeyErrorRedactor.java`: compacta a una línea, redacta secretos/correo/CLABE/cadenas numéricas y limita a 300 caracteres.
- `clinerya-payments/clinerya-payments-infra/src/main/java/com/jclinical/payments/infra/pey/HttpPeyClient.java`, `clinerya-payments/clinerya-payments-infra/src/main/java/com/jclinical/payments/infra/pey/ClinicPeyClientProvider.java` y `clinerya-payments/clinerya-payments-infra/src/main/java/com/jclinical/payments/infra/pey/PeyClientConfiguration.java`: pasan clínica y puerto de evidencia; registran evidencia para creación y cada GET de consulta (incluidas páginas), redactan WARN y extractos/campos persistidos, y preservan el resultado Pey si el puerto falla. La configuración usa `NOOP` cuando no hay bean disponible.
- `clinerya-payments/clinerya-payments-infra/src/main/java/com/jclinical/payments/infra/adapters/out/persistence/JdbcPeyCallEvidence.java`: inserta con conexión propia/autocommit; un error se absorbe y registra solo el tipo de excepción.
- `clinerya-payments/clinerya-payments-infra/src/main/java/com/jclinical/payments/infra/adapters/out/persistence/JdbcDigitalPaymentsReader.java`: lista con filtros y paginación clínica, resumen por clínica y detalle con status/job/evidencia/recibo/webhook/antifraude/casos/bitácora/ledger. Devuelve referencia enmascarada y no selecciona el payload QR, cuerpo crudo del webhook ni charge ID completo.
- `clinerya-payments/clinerya-payments-infra/src/main/java/com/jclinical/payments/infra/config/DigitalPaymentsPersistenceConfig.java`: publica los puertos JDBC de lectura y evidencia.
- Pruebas añadidas: `clinerya-payments/clinerya-payments-infra/src/test/java/com/jclinical/payments/infra/pey/HttpPeyClientTest.java`, `clinerya-payments/clinerya-payments-infra/src/test/java/com/jclinical/payments/infra/pey/PeyErrorRedactorTest.java`, `clinerya-payments/clinerya-payments-infra/src/test/java/com/jclinical/payments/infra/adapters/out/persistence/JdbcDigitalPaymentsSchemaIT.java`, `clinerya-payments/clinerya-payments-infra/src/test/java/com/jclinical/payments/infra/adapters/out/persistence/JdbcDigitalPaymentsReaderIT.java`, `clinerya-payments/clinerya-payments-infra/src/test/java/com/jclinical/payments/infra/adapters/out/persistence/JdbcPeyCallEvidenceIT.java` y `clinerya-payments/clinerya-payments-infra/src/test/java/com/jclinical/payments/infra/config/DigitalPaymentsPersistenceConfigTest.java`; se ajustó `clinerya-payments/clinerya-payments-infra/src/test/java/com/jclinical/payments/infra/pey/PeyClientConfigurationTest.java` al proveedor opcional.

## 2. Pruebas ejecutadas: ROJO → VERDE

- **ROJO** — `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m AUTOMATION_IT_JDBC_URL=jdbc:postgresql://localhost:55432/dpa_verif AUTOMATION_IT_JDBC_USER=postgres AUTOMATION_IT_JDBC_PASSWORD=root; mvn -o test -pl clinerya-payments/clinerya-payments-infra -am -Djacoco.skip=true -Dtest='JdbcDigitalPaymentsSchemaIT,JdbcDigitalPaymentsReaderIT' -Dsurefire.failIfNoSpecifiedTests=false`: falló en `testCompile` porque `JdbcDigitalPaymentsReader` aún no existía (razón esperada antes de implementar el lector).
- **VERDE dirigido + JaCoCo** — el mismo comando Maven con `-Dtest='JdbcDigitalPaymentsSchemaIT,JdbcDigitalPaymentsReaderIT,JdbcPeyCallEvidenceIT,HttpPeyClientTest,PeyErrorRedactorTest,ClinicPeyClientProviderTest,PeyClientConfigurationTest,DigitalPaymentsPersistenceConfigTest'` y sin `-Djacoco.skip`: `BUILD SUCCESS`, 47 tests, 0 fallos/errores. Cobertura de instrucciones real: `JdbcDigitalPaymentsReader` 96.60 %, `JdbcPeyCallEvidence` 89.57 %, `PeyErrorRedactor` 100 %, `HttpPeyClient` 93.59 %, `ClinicPeyClientProvider` 90.91 %, `PeyClientConfiguration` 100 %, `DigitalPaymentsPersistenceConfig` 100 %.
- **Módulo completo** — `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m AUTOMATION_IT_JDBC_URL=jdbc:postgresql://localhost:55432/dpa_verif AUTOMATION_IT_JDBC_USER=postgres AUTOMATION_IT_JDBC_PASSWORD=root PAYMENTS_IT_JDBC_URL=jdbc:postgresql://localhost:55432/dpa_verif PAYMENTS_IT_JDBC_USER=postgres PAYMENTS_IT_JDBC_PASSWORD=root; mvn -o test -pl clinerya-payments/clinerya-payments-infra -am -Djacoco.skip=true`: `BUILD SUCCESS`.
- **Arquitectura/topología** — `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-app -am -Djacoco.skip=true -Dtest='*ArchTest,DomainEventTopologyTest' -Dsurefire.failIfNoSpecifiedTests=false`: `BUILD SUCCESS`; `AutomationIsolationArchTest` 4, `PermissionEnforcementArchTest` 2, `PaymentsIsolationArchTest` 6 y `DomainEventTopologyTest` 3, todos sin fallos.
- `python3 tools/migrations/check_migrations.py`: `Migraciones OK (103 archivos, 0 nuevos)`. `PATH=/home/julio_jcode/Documentos/Clinerya-wt/_briefs/pgshim:$PATH PGPORT_IT=55432 PGPASSWORD_IT=root tools/migrations/payments_digital_payments_schema_test.sh`: `PASS`. `git diff --check`: sin errores.

## 3. No ejecutado

- No se ejecutaron E2E del stack ni pruebas de frontend: no son parte del frente A. No se llamó a ninguna API real.
- Se borró la base temporal `dpa_verif` tras las pruebas.

## 4. Pedidos a otros frentes / decisiones del supervisor

- **Pedidos a otros frentes:** ninguno; los contratos y archivos del resto de frentes no necesitaron cambios.
- **Decisión para revisión:** PostgreSQL no permite referenciar `OLD` en la condición `WHEN` de un trigger `INSERT`. Por eso la bitácora usa un trigger `AFTER INSERT` y otro `AFTER UPDATE OF status` con `WHEN (OLD.status IS DISTINCT FROM NEW.status)`; ambos llaman a la misma función y conservan el comportamiento exigido (incluido no registrar updates sin cambio de estado).

## 5. Mensaje de commit propuesto

**Título:** `CLINYA-3 A: agrega evidencia redactada y lector de pagos digitales`

**Cuerpo:**

```text
RED: ITs de esquema/lector y evidencia, HttpPeyClientTest y PeyErrorRedactorTest; JaCoCo confirma más de 80 % en todo el código nuevo.
GREEN: módulo payments-infra completo, *ArchTest/DomainEventTopologyTest, check_migrations.py y script PostgreSQL de esquema.
No ejecutado: E2E del stack y frontend, fuera del frente A.
```
