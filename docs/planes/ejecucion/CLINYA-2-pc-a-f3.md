# CLINYA-2 · Pey por clínica · Frente A, F3

## Cambios por archivo

| Archivo | Cambio |
| --- | --- |
| `V20261214_1000__payments_webhook_inbox_clinic.sql` | Agrega `clinic_id UUID` nullable y un índice parcial sobre los valores presentes. Documenta el objetivo, los objetos y la reversión. |
| `InboxEntry.java` y `PendingWebhook.java` | Transportan la clínica autenticada. Conservan los constructores históricos con clínica nula. |
| `WebhookOutcome.java` | Agrega `UNKNOWN_KEY`. |
| `PeyWebhookService.java` | Resuelve las credenciales por clave de URL, valida la firma y la frescura con el secreto de esa clínica y guarda su ID. Después de aceptar, intenta registrar la primera verificación en UTC. Si ese registro falla, conserva la respuesta de aceptación y registra un aviso genérico. El método global está obsoleto. |
| `WebhookProcessingService.java` | Comprueba la clínica antes de vincular el cargo o registrar el pago. Una discrepancia deja la fila en `FAILED` con `CLINIC_MISMATCH`, conserva el intent y permite continuar el lote. |
| `PeyWebhookController.java` | Sirve el POST por clave con 404 genérico, 401, 400, 503 y 200. Conserva el límite de 256 KiB. Registra el controlador global obsoleto solo cuando hay secreto de entorno. Los logs del controlador omiten la clave, las cabeceras y el cuerpo. |
| `PeyWebhookConfig.java` | Inyecta el puerto de credenciales y conserva el aviso de configuración ausente para la ruta global. El servicio por clínica arranca sin secreto global. |
| `JdbcPeyWebhookInbox.java` | Guarda la clínica de la fila. Usa parámetros JDBC sin pasar el cuerpo crudo al log TRACE de JdbcTemplate. |
| `JdbcWebhookDispatchInbox.java` | Recupera la clínica nullable al tomar una fila. |
| `JdbcInboxTransactionSource.java` | Excluye cruces de clínica en el reproceso del ledger. |
| `JdbcPostWebhookContext.java` | Excluye las filas de otra clínica del contador antifraude del intent. |
| `PeyWebhookServiceTest.java` | Prueba firma de otra clínica, clave desconocida, clínica sin secreto, verificación en UTC, fallo al marcar y compatibilidad global. |
| `WebhookProcessingServiceTest.java` | Prueba el rechazo por cargo y por referencia. Verifica que el intent queda intacto y la siguiente fila se procesa. |
| `PeyWebhookControllerTest.java` y `PeyWebhookConfigTest.java` | Prueban las respuestas por clave, el contenido del 404 y el registro condicional de la ruta antigua. |
| `JdbcPeyWebhookInboxIT.java` | Comprueba escritura y lectura de `clinic_id` y lectura de una fila escrita con el formato antiguo. |
| `PaymentWebhookPipelineIT.java` | Comprueba en PostgreSQL el fallo permanente, la continuidad del lote y la exclusión del aviso ajeno al reprocesar o calcular señales. |
| `payments_webhook_inbox_clinic_schema_test.sh` | Verifica tipo, nulabilidad, índice, filas históricas, reversión y reaplicación. Crea y borra una base temporal con prefijo `pca_`. |
| `payments_b8_b9_it.sh` y `payments_b12_jobs_it.sh` | Incluyen F3 en los esquemas mínimos de ambas pruebas, porque sus flujos leen la bandeja. |

## Pruebas y evidencia

### ROJO

```bash
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m
mvn -o test -pl clinerya-payments/clinerya-payments-infra -am -Djacoco.skip=true -Dtest=PeyWebhookControllerTest#theClinicRouteAcceptsItsSignedNotificationWithoutTheGlobalSecret -Dsurefire.failIfNoSpecifiedTests=false
mvn -o test -pl clinerya-payments/clinerya-payments-infra -am -Djacoco.skip=true -Dtest=PeyWebhookServiceTest,WebhookProcessingServiceTest,PeyWebhookControllerTest,PeyWebhookConfigTest,JdbcPeyWebhookInboxIT,PaymentWebhookPipelineIT -Dsurefire.failIfNoSpecifiedTests=false
docker exec clinerya-impl-postgres-1 psql -X -U postgres -d pca_f3_73582 -v ON_ERROR_STOP=1 -c 'SELECT clinic_id FROM payments.pey_webhook_inbox LIMIT 0'
PATH=/home/julio_jcode/Documentos/Clinerya-wt/_briefs/pgshim:$PATH bash tools/migrations/payments_webhook_inbox_clinic_schema_test.sh
```

- MockMvc ejecutó una prueba. El POST por clínica obtuvo 404 en vez de 200 porque no había ruta registrada.
- El reactor focalizado falló en `testCompile` de Payments dominio. Faltaban la sobrecarga por clave, `UNKNOWN_KEY`, el nuevo constructor y `clinicId` en los registros.
- PostgreSQL contestó `column "clinic_id" does not exist` con las migraciones de la fase anterior. El script de esquema llegó a F3 y falló porque el archivo SQL aún no existía.

### VERDE focalizado y PostgreSQL

Se creó `pca_f3_73582` en el PostgreSQL de pruebas. Antes del ROJO se aplicaron las 93 migraciones existentes en el orden de `ls -1 clinerya-app/src/main/resources/db/migration/*.sql | sort -V`, mediante `docker exec -i clinerya-impl-postgres-1 psql -X -U postgres -d pca_f3_73582 -q -v ON_ERROR_STOP=1 < "$sql"`. Después se aplicó F3 como migración 94. Para los IT se configuraron `PAYMENTS_IT_JDBC_URL=jdbc:postgresql://localhost:55432/pca_f3_73582`, `PAYMENTS_IT_JDBC_USER=postgres` y la contraseña de pruebas del brief.

```bash
docker exec -i clinerya-impl-postgres-1 psql -X -U postgres -d pca_f3_73582 -v ON_ERROR_STOP=1 < clinerya-app/src/main/resources/db/migration/V20261214_1000__payments_webhook_inbox_clinic.sql
mvn -o test -pl clinerya-payments/clinerya-payments-infra -am -Djacoco.skip=true -Dtest=PeyWebhookServiceTest,WebhookProcessingServiceTest,PeyWebhookControllerTest,PeyWebhookConfigTest,JdbcPeyWebhookInboxIT,PaymentWebhookPipelineIT -Dsurefire.failIfNoSpecifiedTests=false "-DargLine=-javaagent:/home/julio_jcode/.m2/repository/org/jacoco/org.jacoco.agent/0.8.12/org.jacoco.agent-0.8.12-runtime.jar=destfile=/tmp/pca_f3_73582.exec,includes=com.jclinical.payments.*"
python3 tools/migrations/check_migrations.py
PATH=/home/julio_jcode/Documentos/Clinerya-wt/_briefs/pgshim:$PATH bash tools/migrations/payments_webhook_inbox_clinic_schema_test.sh
```

- La primera corrida del reactor tras implementar encontró un error de compilación por la visibilidad de la constante de ruta usada en `@RequestMapping`. Al corregirla, pasaron 79 pruebas con 0 fallos, 0 errores y 0 omitidas. De ellas, 18 fueron IT en PostgreSQL, 4 de bandeja y 14 de pipeline.
- El validador informó `Migraciones OK (94 archivos, 0 nuevos).` La invocación por defecto revisa las versiones duplicadas. También ejecuté la función `check_migrations` del mismo script contra el listado de `HEAD` y el del disco para incluir el SQL sin commitear. Confirmó 94 archivos, 1 agregado y ninguna infracción.
- El script de esquema pasó sus seis comprobaciones y eliminó su base temporal.

Con las mismas variables `PAYMENTS_IT_JDBC_*`, ejecuté los IT de regresión de jobs y luego eliminé la base temporal.

```bash
mvn -o test -pl clinerya-payments/clinerya-payments-infra -am -Djacoco.skip=true -Dtest=JdbcPaymentJobsStoreIT,PaymentJobsFlowIT -Dsurefire.failIfNoSpecifiedTests=false
docker exec -i clinerya-impl-postgres-1 psql -U postgres -d postgres -v ON_ERROR_STOP=1 -c 'DROP DATABASE pca_f3_73582'
docker exec -i clinerya-impl-postgres-1 psql -U postgres -d postgres -v ON_ERROR_STOP=1 -Atc "SELECT count(*) FROM pg_database WHERE datname = 'pca_f3_73582'"
```

- Pasaron 26 pruebas de jobs, 11 del almacén y 15 de flujo, con 0 fallos, 0 errores y 0 omitidas.
- PostgreSQL confirmó `DROP DATABASE` y la consulta de comprobación devolvió `0`.

### Suite completa, cobertura y arquitectura

```bash
mvn -o test -pl clinerya-payments/clinerya-payments-infra -am -Djacoco.skip=true "-DargLine=-javaagent:/home/julio_jcode/.m2/repository/org/jacoco/org.jacoco.agent/0.8.12/org.jacoco.agent-0.8.12-runtime.jar=destfile=/tmp/pca_f3_73582.exec,includes=com.jclinical.payments.*"
mvn -o test -pl clinerya-app -am -Djacoco.skip=true -Dtest='*ArchTest,DomainEventTopologyTest' -Dsurefire.failIfNoSpecifiedTests=false
```

- Suite completa con `BUILD SUCCESS`. Pasaron 404 pruebas de dominio y 211 de infraestructura de Payments, con 0 fallos, 0 errores y 0 omitidas. El reactor registró una omitida en la dependencia Agenda.
- JaCoCo 0.8.12 ejecutó 71 de las 72 líneas Java ejecutables nuevas o modificadas **(98,6 %)**, al cruzar la cobertura por línea de ambas corridas instrumentadas con las líneas añadidas en `git diff --unified=0`. La línea sin cobertura es la excepción por tolerancia de firma no positiva.
- Arquitectura y topología con `BUILD SUCCESS`. Pasaron 15 pruebas, incluidas 6 de `PaymentsIsolationArchTest` y 3 de `DomainEventTopologyTest`, con 0 fallos, 0 errores y 0 omitidas.

## Lo no ejecutado

- El E2E de dos clínicas con la aplicación completa corresponde al frente C, fase F6. La ruta por clínica se probó con MockMvc, y la bandeja y su procesamiento con PostgreSQL local.
- Las llamadas reales a Pey, los cobros y el despliegue quedan fuera de la fase. Las pruebas usaron dobles, HTTP local y PostgreSQL de pruebas.
- Los scripts B8/B9 y B12 preparan esquemas parciales. Se validó su sintaxis Bash y se lanzaron sus clases directamente en la base `pca_` con las 94 migraciones.

## Pedidos a otros frentes y decisiones de integración

1. **Supervisor y Auth.** `clinerya-auth/clinerya-auth-infra/src/main/java/com/jclinical/auth/infra/security/SecurityConfig.java` solo permite sin sesión la URL sin clave. Al integrar, añadir una regla sin sesión para el POST por clínica con un único segmento de clave y probarlo con filtros activos. `JwtAuthenticationFilter.java` registra el URI en DEBUG, de modo que también debe omitir o redactar ese segmento en sus logs antes de exponer la ruta. Los dos archivos quedan fuera del reparto del frente A.
2. **Supervisor y jobs.** `JdbcPaymentJobsStore.java`, bajo `infra/jobs`, aún usa la bandeja sin filtro por clínica para decidir el cierre de un intent. El cierre puede quedar aplazado por una fila de otra clínica aunque el despacho la haya rechazado. El adaptador queda fuera de la propiedad de F3. Filtrar sus lecturas por la clínica del intent y preservar la compatibilidad de las filas nulas al integrar.
3. **Supervisor, idempotencia.** La migración asignada agrega columna e índice y conserva las restricciones únicas globales de `webhook_id` y `(transaction_id, event_type)`. Una colisión entre clínicas se resuelve antes del despacho como repetición o duplicado. La garantía de que cada clínica siga recibiendo sus avisos frente a esas colisiones necesita una decisión sobre el alcance de los índices, los usos por jobs y la convivencia con filas globales. El guard del despacho evita la liquidación ajena, pero la deduplicación global puede impedir el procesamiento de un aviso legítimo.
4. **Frentes B y C.** F4 debe publicar y rotar la URL relativa de §3. Para F6, registrar una URL y un secreto de prueba por clínica en el Pey simulado. El supervisor conserva la decisión de retirar la ruta global.
5. **Supervisor, verificación concurrente.** La marca de F1 hace CAS sobre `webhook_verified_at IS NULL` por clínica. Con el puerto de F0, la marca posterior a una entrega aceptada no distingue una rotación de secreto ocurrida entre la lectura de credenciales y la escritura. Si se requiere que siempre certifique la versión vigente, el CAS necesita una condición por versión de credencial.

## Mensaje de commit propuesto

```text
CLINYA-2 Pey por clinica F3: recibe y aísla webhooks por clínica

Verifica la firma con el secreto que corresponde a la clave de URL y
guarda la clínica autenticada con el aviso. Rechaza CLINIC_MISMATCH antes
de enlazar o liquidar el intent. Restringe el reproceso y las señales
antifraude a la clínica. Registra la ruta global solo con secreto.

RED: la ruta devolvía 404, el contrato de recepción aún no compilaba
con clínica y PostgreSQL no tenía clinic_id.
GREEN: 79 pruebas focalizadas, 26 IT de jobs, 615 pruebas de Payments,
15 de arquitectura y topología y seis comprobaciones de esquema.
JaCoCo cubrió 71 de 72 líneas Java ejecutables modificadas.

El E2E F6, las llamadas reales y el despliegue quedaron fuera.
La integración requiere permitir el POST sin sesión en Auth y evitar
que el URI con la clave se registre en logs.
```

