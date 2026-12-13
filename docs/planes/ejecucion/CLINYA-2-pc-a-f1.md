# CLINYA-2 · Pey por clínica · Frente A, F1

## Cambios por archivo

| Archivo | Cambio |
| --- | --- |
| `V20261214_0900__payments_pey_credentials.sql` | Crea la tabla de credenciales, con índice único para la clave de URL e índice único parcial para la huella. Mantiene el CHECK de la referencia de cuenta, acepta referencias nulas y retira `api_key_ref` y su CHECK. Documenta la reversión y su requisito de completar las referencias nulas. |
| `payments_m1_schema_test.sh` | Prueba M1 y actualiza una cuenta previa con F1. Comprueba la referencia nula, el rechazo de valores vacíos o con espacios y el retiro de la columna antigua. |
| `payments_pey_credentials_schema_test.sh` | Verifica el esquema en una base nueva después de M1, incluidas las dos unicidades, los valores predeterminados y los CHECK de longitud y de presencia conjunta de API key cifrada y huella. |
| `PeyCredentialsConfig.java` | Registra el cifrador con las mismas propiedades que Automation y expone el puerto sin condicionar el bean a la emisión. |
| `JdbcClinicPeyCredentialsRepository.java` | Cifra ambos secretos con `FieldCipher`, calcula SHA-256 sobre la API key UTF-8, guarda por upsert y permite eliminar los secretos con `NULL`. Conserva la primera verificación del webhook con CAS y actualiza la versión al escribir. Traduce la colisión del índice de huella. Las demás violaciones de integridad conservan su categoría y código SQLSTATE en la excepción sin detalle de la fila. |
| `PeyCredentialsConfigTest.java` | Comprueba con `ApplicationContextRunner` que los dos cifradores se resuelven por nombre y que el puerto existe con emisión desactivada. Usa un consumidor de prueba con el mismo parámetro que Automation. |
| `JdbcClinicPeyCredentialsRepositoryTest.java` | Verifica SQL y parámetros con mocks, incluido mapeo, huella SHA-256, lecturas exactas, enlace de instantes en UTC y CAS. |
| `JdbcClinicPeyCredentialsRepositoryIT.java` | Verifica cifrado GCM V2 en PostgreSQL, ida y vuelta, ambos tipos de colisión, errores de integridad sin detalle, borrado de la huella, búsqueda exacta y marcas de verificación. |
| `JdbcClinicPeyAccountRepositoryTest.java` | Verifica el mapeo y guardado de una cuenta sin referencia de Pey. |
| `DepositPolicyAndAccountIT.java` | Comprueba que dos clínicas pueden guardar cuentas sin referencia de Pey, incluso al convertir una cuenta existente. |

## Pruebas y evidencia

### Esquema · ROJO → VERDE

```bash
PATH=/home/julio_jcode/Documentos/Clinerya-wt/_briefs/pgshim:$PATH tools/migrations/payments_pey_credentials_schema_test.sh
PATH=/home/julio_jcode/Documentos/Clinerya-wt/_briefs/pgshim:$PATH tools/migrations/payments_m1_schema_test.sh
python3 tools/migrations/check_migrations.py
bash -n tools/migrations/payments_m1_schema_test.sh tools/migrations/payments_pey_credentials_schema_test.sh
```

- ROJO antes de F1, ambos scripts terminaron con código 1. Credenciales mostró `FAIL: existe la tabla de credenciales (esperado: 1; obtenido: 0)`. M1 llegó a la inserción con referencia nula y PostgreSQL informó `null value in column "pey_account_ref" of relation "clinic_pey_accounts" violates not-null constraint`.
- VERDE con F1, los dos scripts terminaron con código 0. La salida incluyó `PASS: se rechaza una huella repetida entre clinicas`, `PASS: pey_account_ref nulo se acepta` y `PASS: F1 retira la columna api_key_ref`, seguido del resultado satisfactorio de cada script.
- El validador devolvió `Migraciones OK (93 archivos, 0 nuevos)` en su modo sin referencia. Con la misma función `check_migrations` se compararon los nombres del disco con `git ls-tree -r --name-only HEAD -- clinerya-app/src/main/resources/db/migration` y los cambios de archivos históricos con `git diff --name-only HEAD -- clinerya-app/src/main/resources/db/migration`. Resultado sin violaciones, 93 archivos y 1 nuevo sin seguimiento. La validación de sintaxis Bash también terminó con código 0.

### Java · ROJO → VERDE

Se usaron Java 21 y `MAVEN_OPTS=-Xmx768m`. Para los IT se aplicaron las 93 migraciones a la base temporal `pca_f1_credentials_12831`, vacía al inicio, ordenadas con `ls clinerya-app/src/main/resources/db/migration/*.sql | sort -V`. Cada archivo se aplicó con `docker exec -i clinerya-impl-postgres-1 psql -U postgres -d pca_f1_credentials_12831 -v ON_ERROR_STOP=1 < "$migration"`. Los IT usaron las variables `PAYMENTS_IT_JDBC_*` del brief para esa base.

```bash
mvn -o test -pl :clinerya-payments-infra -am -Djacoco.skip=true -Dtest=PeyCredentialsConfigTest,JdbcClinicPeyCredentialsRepositoryTest,JdbcClinicPeyCredentialsRepositoryIT,JdbcClinicPeyAccountRepositoryTest,DepositPolicyAndAccountIT -Dsurefire.failIfNoSpecifiedTests=false
mvn -o test -pl :clinerya-payments-infra -am -Djacoco.skip=true -Dtest=PeyCredentialsConfigTest -Dsurefire.failIfNoSpecifiedTests=false
mvn -o test -pl :clinerya-payments-domain,:clinerya-payments-infra -am -Djacoco.skip=true
mvn -o test -pl clinerya-app -am -Djacoco.skip=true -Dtest='*ArchTest,DomainEventTopologyTest' -Dsurefire.failIfNoSpecifiedTests=false
```

- ROJO de compilación con la primera orden. Los tests de credenciales referían a `JdbcClinicPeyCredentialsRepository`, símbolo ausente antes de F1.
- ROJO de compilación con la segunda orden, dejando temporalmente fuera los dos archivos nuevos de prueba del repositorio. Maven señaló el símbolo ausente `PeyCredentialsConfig`. Los archivos se restauraron al terminar la orden.
- VERDE al repetir la primera orden con la base temporal. **24 pruebas**, 0 fallas, 0 errores, 0 omitidas. Correspondieron a 1 de configuración, 4 unitarias del repositorio cifrado, 8 IT del repositorio cifrado, 6 unitarias de cuenta y 5 IT de cuenta y política.
- VERDE del reactor de Payments. **395 pruebas** de dominio y **202** de infraestructura, sin fallas, errores ni omisiones en esos dos módulos. La dependencia Agenda informó una prueba omitida.

