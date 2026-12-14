# CLINYA-2 · Pey por clínica · Frente B · F4

## Cambios por archivo

Se retomó el código de F4 que ya estaba en el worktree. Al inicio, `git diff` estaba vacío y `git status` mostraba los archivos de F4 sin seguimiento. Se conservaron esos archivos y se corrigieron el formato HTTP de las verificaciones, la invalidación de caché tras verificar y el tratamiento de un conflicto detectado al confirmar la transacción.

| Ruta o archivo | Cambio |
| --- | --- |
| `clinerya-core/…/payments/CodiBankAccountsPort.java` | Contrato de lectura de cuentas CoDi de la clínica, con identificador y nombre. |
| `domain/settings/ManagePeySettingsUseCase.java` | Operaciones protegidas, entradas de escritura y tipos de eliminación. |
| `domain/settings/PeySettingsService.java` | Valida permisos, secretos y elegibilidad. Administra la cuenta y las verificaciones, rota la URL y audita. Una verificación exitosa actualiza la fecha UTC e invalida el proveedor. |
| `domain/settings/PeySettingsView.java` | Vista con presencia de los secretos, pista de la API key y ruta relativa del webhook. |
| `domain/settings/ConnectionTestResult.java` | Los cuatro estados del contrato y el mensaje seguro. |
| `domain/settings/ClinicBankAccountsPort.java` | Puerto de salida de Payments basado en el catálogo CoDi de Core. |
| `domain/settings/PeyConnectionCheckPort.java` | Comprobación de la credencial y clasificación del resultado. |
| `domain/settings/PeySettingsAuditPort.java` | Seis acciones y los metadatos de su ejecución. |
| `domain/settings/PeySettingsPermissionPort.java` | Consulta del permiso de administración de integraciones. |
| `infra/adapters/in/web/PeySettingsController.java` | Siete rutas del contrato, 409 por duplicado o concurrencia, entradas JSON con errores saneados y respuesta explícita con nulos e instantes ISO-8601. Usa el formato global de 400 y 403. |
| `infra/settings/PeyConnectionChecker.java` | Consulta GET con Bearer, sin redirecciones, con límites de un segundo para conectar y dos para recibir. Clasifica por código HTTP. |
| `infra/settings/JdbcPeySettingsAudit.java` | Inserta metadatos de auditoría en UTC dentro de la transacción de la operación. |
| `infra/settings/PeySettingsConfig.java` | Ensambla los puertos de F4 y F0, genera claves de URL a partir de 32 bytes aleatorios e invalida la caché tras confirmar la escritura. |
| `infra/settings/TransactionalPeySettingsUseCase.java` | Lecturas con snapshot y escrituras serializables. F0 expone un upsert, por lo que la protección contra actualizaciones obsoletas vive en la transacción. El SQLSTATE `40001` al confirmar se trata como conflicto. |
| `clinerya-app/…/payments/CodiBankAccountsAdapter.java` | Usa `ManageOpeningBalancesUseCase.listBankAccounts` de Contabilidad. Expone cuentas activas de débito, de tipo bancario, en MXN y de la clínica pedida. |
| `clinerya-app/…/payments/PeySettingsPermissionAdapter.java` | Delega `MANAGE_INTEGRATIONS` a `StaffPermissionCheckerPort`, como Automation. |
| `clinerya-app/…/payments/PeySettingsUserResolver.java` | Resuelve el principal autenticado por el puerto público de Users. |
| `V20261214_1100__payments_pey_settings_audit.sql` | Crea la bitácora con sus cinco columnas, restricción por acción e índice por clínica e instante. |
| `tools/migrations/pey_settings_audit_schema_test.sh` | Comprueba estructura, acciones y zona de las fechas en una base temporal `pcb_`. |
| `InMemoryPeySettings.java`, `PeySettingsServiceTest.java` | Dobles de los puertos de F0 y pruebas del flujo de dominio. |
| `PeySettingsControllerTest.java`, `PeySettingsAdaptersTest.java` | MockMvc standalone con serialización completa en Jackson, permisos en cada ruta y ausencia de secretos en respuestas y logs. Prueba el mapeo de los tres adaptadores de App. |
| `PeyConnectionCheckerTest.java`, `PeySettingsConfigTest.java` | HTTP local falso y pruebas de confirmación, reversión e invalidación. |
| `JdbcPeySettingsAuditIT.java` | Comprueba la bitácora real, su fecha UTC y que un rollback revierte el registro. |

## Pruebas y resultados

Los comandos Maven usaron `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m`.

### ROJO comprobado

Las trazas recuperadas de la ejecución anterior muestran que faltaban los tipos de settings, el verificador HTTP y el controlador al compilar sus primeras pruebas. El primer script de esquema falló al abrir la migración que aún faltaba. Los siguientes comandos reprodujeron tres fallos de comportamiento durante la reanudación.

```sh
mvn -o test -pl clinerya-app -am -Djacoco.skip=true -Dtest='PeySettingsServiceTest,PeySettingsControllerTest,PeyConnectionCheckerTest,PeySettingsConfigTest,PeySettingsAdaptersTest' -Dsurefire.failIfNoSpecifiedTests=false
mvn -o test -pl clinerya-payments/clinerya-payments-infra -am -Djacoco.skip=true -Dtest='PeySettingsServiceTest,PeySettingsConfigTest#configReportsARejectedSerializableCommitAsAConflictAndLeavesCacheAlone' -Dsurefire.failIfNoSpecifiedTests=false
mvn -o test -pl clinerya-payments/clinerya-payments-infra -am -Djacoco.skip=true -Dtest='PeySettingsConfigTest#configReportsARejectedSerializableCommitAsAConflictAndLeavesCacheAlone' -Dsurefire.failIfNoSpecifiedTests=false
```

1. MockMvc esperaba una fecha ISO-8601 y recibió segundos de época. Las otras 36 pruebas focalizadas pasaron.
2. La aserción nueva del servicio encontró una sola invalidación tras guardar y verificar la API key. La prueba del gestor de transacciones se omitió en esa ejecución porque falló primero el dominio.
3. El gestor JDBC devolvió `TransactionSystemException` al recibir SQLSTATE `40001` en el commit, en vez de `CannotSerializeTransactionException`.

La primera repetición focalizada después de corregir el servicio reveló una aserción previa que contaba también la operación de preparación. Se ajustó para medir las invalidaciones que agrega el borrado.

### VERDE y verificación

La repetición del primer comando focalizado dio **38 pruebas en verde**. Pasaron 20 de dominio, 9 de HTTP local, 3 de configuración transaccional, 3 de MockMvc y 3 de adaptadores.

```bash
export PATH=/home/julio_jcode/Documentos/Clinerya-wt/_briefs/pgshim:$PATH
tools/migrations/pey_settings_audit_schema_test.sh
python3 tools/migrations/check_migrations.py
```

El script pasó contra PostgreSQL. Comprobó las cinco columnas, las seis acciones admitidas, el rechazo de acciones desconocidas y la conservación del instante. El validador revisó los 93 archivos sin detectar versiones repetidas.

```bash
(
  set -euo pipefail
  db="pcb_f4_${BASHPID:-$$}"
  docker exec -i clinerya-impl-postgres-1 createdb -U postgres "$db"
  trap 'docker exec -i clinerya-impl-postgres-1 dropdb -U postgres --if-exists "$db"' EXIT
  migrations=clinerya-app/src/main/resources/db/migration
  mapfile -t scripts < <(ls "$migrations"/*.sql | sort -V)
  for file in "${scripts[@]}"; do
    docker exec -i clinerya-impl-postgres-1 psql -U postgres -d "$db" -v ON_ERROR_STOP=1 < "$file"
  done
  export PAYMENTS_IT_JDBC_URL="jdbc:postgresql://localhost:55432/$db"
  export PAYMENTS_IT_JDBC_USER=postgres PAYMENTS_IT_JDBC_PASSWORD="${PCB_TEST_POSTGRES_PASSWORD:?}"
  mvn -o test -pl clinerya-payments/clinerya-payments-infra -am -Djacoco.skip=true -Dtest=JdbcPeySettingsAuditIT -Dsurefire.failIfNoSpecifiedTests=false
)
```

Pasó `JdbcPeySettingsAuditIT` con **1 prueba** tras aplicar las 93 migraciones del worktree en una base PostgreSQL vacía. El comando usó la contraseña local de pruebas indicada en el brief. Se comprobó después que ya no quedaban bases `pcb_`.

```sh
mvn -o test -pl clinerya-app -am
mvn -o test -pl clinerya-app -am -Djacoco.skip=true -Dtest='*ArchTest,DomainEventTopologyTest' -Dsurefire.failIfNoSpecifiedTests=false
mvn -o -pl clinerya-coverage -am org.jacoco:jacoco-maven-plugin:0.8.12:report-aggregate
```

- Reactor completo en verde, con **2.947 aprobadas**, una omitida y cero fallos o errores. La omisión es una prueba preexistente de `OnlineBookingServiceDstTest` marcada como deshabilitada por el defecto DST conocido.
- Verificación dedicada en verde, con **15 pruebas**. Pasaron `PaymentsIsolationArchTest` (6), `PermissionEnforcementArchTest` (2), `DomainEventTopologyTest` (3) y `AutomationIsolationArchTest` (4).
- JaCoCo agregado para los fuentes Java de producción de F4, con **92,42 % de líneas** (244/264) y **95,16 % de ramas** (118/124). El IT JDBC se ejecutó por separado con JaCoCo deshabilitado.

## Lo no ejecutado

- El arranque completo de Spring y el E2E de dos clínicas quedaron para la integración. Esta rama parte de F0 y los puertos de credenciales y del proveedor se prueban con dobles.
- Las llamadas a Pey real y los cobros quedan fuera de la autorización de F4.
- No se encontró la skill `ecc:tdd-workflow` en la instalación. Se siguió el procedimiento TDD del brief y se documentaron los fallos observados.

## Pedidos a otros frentes

- **Frente A e integración**. Conectar las implementaciones de `ClinicPeyCredentialsPort` y `PeyClientProvider`, aplicar F1 y F3 antes de F4 y verificar el arranque con el gestor de transacciones de la app. Una petición de webhook iniciada antes de una rotación o un cambio de secreto debe acreditar únicamente las credenciales con las que se validó. Confirmar esa guarda en F3 y evitar registrar la ruta pública completa que incluye la clave.
- **Frente C**. Consumir `webhookPath` como ruta relativa y anteponer el origen público. El selector contiene cuentas activas de débito bancarias en MXN. Borrar la API key apaga la cuenta. Borrar solo el secreto deja `canActivate=false` y conserva el estado `active` existente, según la regla específica de borrado.

## Mensaje de commit propuesto

```text
CLINYA-2 Pey por clinica F4: habilita ajustes y auditoría

Agrega la configuración de Pey por clínica, el catálogo CoDi, la
comprobación de conexión de solo lectura y la bitácora de cambios.
Aplica MANAGE_INTEGRATIONS y mantiene las credenciales fuera de la
respuesta HTTP.

RED: MockMvc recibió segundos de época en lugar de ISO-8601.
La verificación exitosa no invalidaba la caché y un SQLSTATE 40001
al confirmar quedaba envuelto como error de transacción.

GREEN: pasan 38 pruebas focalizadas, el IT de bitácora en PostgreSQL,
el esquema, el reactor completo y 15 pruebas de arquitectura y
topología. JaCoCo cubre 92,42 % de las líneas Java nuevas.

El arranque completo de Spring queda para integrar F1/F2 y el E2E
de dos clínicas queda para F6. Todas las pruebas de HTTP de F4
usaron Pey simulado.
```
