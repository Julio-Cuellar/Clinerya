# CLINYA-3 · Ajustes de agentes (frente A)

## 1. Cambios realizados

- `clinerya-automation-domain/.../AgentDescriptor.java`: añade `requiresDataNotice` conservando el constructor previo de tres argumentos.
- `clinerya-automation-domain/.../AgentCredentialsPort.java`: añade guardar, borrar y leer fechas de verificación/aceptación para cada clínica y proveedor.
- `clinerya-automation-domain/.../ChannelSettings.java`: elimina las propiedades Gemini y agrega `activeAgent` nullable.
- `clinerya-automation-domain/.../ManageChannelSettingsUseCase.java`: define `updateAgent`, `DEEPSEEK_API_KEY`, vistas de agentes y respuesta de prueba de conexión según el contrato.
- `clinerya-automation-domain/.../ChannelSettingsService.java`: valida el modelo por catálogo, conserva las claves por proveedor, registra el aviso, actualiza verificaciones y exige agente y canal verificados para activar.
- `clinerya-automation-infra/.../JdbcChannelSettingsRepository.java`: persiste `active_agent`; deja de leer las columnas Gemini.
- `clinerya-automation-infra/.../JdbcAgentCredentialsRepository.java` (nuevo): CRUD por clínica/proveedor, `FieldCipher`, selección del agente activo y metadatos de verificación/aviso.
- `clinerya-automation-infra/.../AgentSettingsConfig.java` (nuevo): configura el catálogo mediante `app.automation.agents`, valida proveedores, ids duplicados y modelos por defecto; define Telegram no disponible como fallback.
- `clinerya-automation-infra/.../ChannelSettingsController.java` y `TransactionalChannelSettingsUseCase.java`: agrega `PUT /settings/agent` y elimina el método Gemini.
- `clinerya-app/src/main/resources/application.yml`: añade los catálogos Gemini y DeepSeek del contrato.
- `clinerya-app/src/main/resources/db/migration/V20261215_0900__automation_agent_credentials.sql` (nuevo): crea credenciales, añade `active_agent` y migra las credenciales Gemini existentes.
- `tools/migrations/automation_agent_credentials_schema_test.sh` (nuevo): valida relleno, cifrado ya almacenado y restricción de proveedor.
- Pruebas: agrega pruebas de catálogo, servicio, JSON de settings/conexión e IT de credenciales. Elimina `LegacyGeminiCredentials` y su prueba.

## 2. Pruebas

- **ROJO:** `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-automation/clinerya-automation-domain -am -Djacoco.skip=true -Dtest=AgentDescriptorTest -Dsurefire.failIfNoSpecifiedTests=false` — falló al compilar la prueba por la firma/propiedad ausente de `requiresDataNotice`, que era el cambio requerido.
- **VERDE:** `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-automation/clinerya-automation-domain -am -Djacoco.skip=true -Dtest=AgentDescriptorTest,ChannelSettingsServiceTest -Dsurefire.failIfNoSpecifiedTests=false` — BUILD SUCCESS, 4 pruebas; sin fallos ni errores.
- `PATH=/home/julio_jcode/Documentos/Clinerya-wt/_briefs/pgshim:$PATH PGPORT_IT=55432 PGPASSWORD_IT=root tools/migrations/automation_agent_credentials_schema_test.sh` — PASS.
- `python3 tools/migrations/check_migrations.py` — PASS (96 archivos, 0 nuevos inválidos).
- `git diff --check` — sin errores.
- Se creó `ca_agents_settings` con `mkdb.sh` y se eliminó al terminar.

## 3. No ejecutado

- No se ejecutó el IT `JdbcAgentCredentialsIT`: requiere la compilación del módulo infra y conexión `AUTOMATION_IT_JDBC_URL`.
- No se ejecutaron `AgentSettingsConfigTest`, `ChannelSettingsJsonContractTest`, todas las pruebas del módulo infra, el reactor completo ni `*ArchTest,DomainEventTopologyTest`.
- `mvn -o test -pl clinerya-automation/clinerya-automation-infra -am -Djacoco.skip=true -DskipTests` terminó en compilación fallida de `AutomationConfig.java`: referencia la clase `LegacyGeminiCredentials` eliminada y usa la firma anterior de `ChannelSettingsService`.
- No se han comprobado cobertura ≥ 80 %, permisos en ejecución ni inicio completo de Spring.

## 4. Pedidos a otros frentes / decisiones

- **Frente B (dueño de `AutomationConfig.java`):** cablear `AgentCredentialsPort` al adaptador Gemini/ConversationAgent y actualizar la construcción de `ChannelSettingsService` para inyectar `AgentCatalogPort`, `AgentCredentialsPort` y `TelegramReadinessPort`. La referencia a `LegacyGeminiCredentials` y la firma anterior son los errores actuales de compilación.
- **Supervisor:** resolver consumidores existentes del modelo retirado (`GeminiIntentInterpreter` y pruebas asociadas usan `geminiApiKey/geminiModel` en `ChannelSettings`). El contrato excluye tocar el intérprete, mientras que este frente debe eliminar esas propiedades; esta integración requiere adaptar sus dobles/pruebas o decidir cómo mantener ambas restricciones.
- No se modificaron archivos de B, C o D.

## 5. Mensaje de commit propuesto

**Título:** `CLINYA-3 agentes-settings: configura catálogo y credenciales por proveedor`

**Cuerpo:**

```text
RED: AgentDescriptorTest fallaba porque AgentDescriptor no exponía requiresDataNotice.
GREEN: pruebas de dominio 4/4, schema test de credenciales y check_migrations.py pasan.
No ejecutado: IT JDBC, pruebas infra, reactor completo, PermissionEnforcementArchTest y DomainEventTopologyTest; infra bloqueada por la integración pendiente de AutomationConfig y consumidores legacy de ChannelSettings.
```
