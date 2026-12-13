# CLINYA-3 · Frente F — OpenRouter

Fecha: 2026-12-13. Cambios sin commitear para revisión e integración del supervisor.

## 1. Qué hice

- Dominio (`clinerya-automation-domain`): añadí `AgentProvider.OPENROUTER` después de `DEEPSEEK` y `OPENROUTER_API_KEY`; extendí el guardado y borrado por proveedor, el aviso obligatorio de datos y la desactivación del asistente cuando cambia la configuración. Actualicé pruebas de dominio.
- Configuración y API (`application.yml`, `AgentSettingsConfig`, `AgentProvidersConfig`, `AutomationConfig`, `ChannelSettingsJsonContractTest`): el catálogo exige los tres agentes en el orden contractual. OpenRouter tiene catálogo propio, `requires-data-notice: true` y URL base configurable por `app.automation.openrouter.base-url` / `OPENROUTER_BASE_URL`. El JSON incluye tres agentes.
- Adaptadores (`infra/adapters/out/chatcompletions`, `deepseek`, `openrouter`, `RoutingConversationModel`, `ChannelConnectionChecker`): extraje la lógica Chat Completions compartida; DeepSeek conserva su comportamiento `thinking` y OpenRouter no envía ese campo, añade `X-Title: Clinerya` y usa errores saneados. Se añadió el modelo OpenRouter, enrutamiento y comprobación de clave por `GET /key`.
- Persistencia (`V20261215_1300__automation_openrouter_provider.sql`, `JdbcAgentCredentialsIT`, `tools/migrations/automation_openrouter_provider_schema_test.sh`): amplié ambos CHECK sin modificar migraciones aplicadas y añadí la prueba de esquema e IT.
- Frontend (`AgentSelector.tsx`, `AgentSelector.test.tsx`, `types.ts`): opciones derivadas de `view.agents`, tipos OpenRouter y aviso dinámico que menciona el proveedor y el reenvío a terceros.
- Doble/E2E (`tools/e2e/stack-pc/fake_ai.py`, `compose.yml`, `compose.real.yml`, `agents_telegram_e2e.py`, `README.md`): agregué endpoints y respuestas falsas OpenRouter y un escenario automatizado documentado. Solo edité estos archivos; no inicié ni ejecuté el stack.
- Contratos (`CLINYA-3-contratos.md`): nota inicial que actualiza la lista a GEMINI, DEEPSEEK, OPENROUTER.

## 2. Datos públicos confirmados

Consulta GET pública sin clave, el 2026-12-13. URL base `https://openrouter.ai/api/v1`; Chat Completions usa `/chat/completions` y `Authorization: Bearer`. `HTTP-Referer` y `X-Title` son opcionales. Tool calls siguen el formato OpenAI `tool_calls` y resultados `tool` con `tool_call_id`. OpenRouter ofrece el parámetro `reasoning` para modelos compatibles; no hace falta enviarlo y el adaptador no lo fija. `GET /api/v1/key` autenticado devuelve la información/estado de la clave sin ejecutar inferencia; el adaptador clasifica 401 y sanea el resto de errores.

Catálogo inicial, todos con `tools` en `supported_parameters` en `GET https://openrouter.ai/api/v1/models`:

1. `~deepseek/deepseek-flash-latest`.
2. `deepseek/deepseek-v4.1-flash`.
3. `~deepseek/deepseek-pro-latest`.
4. `meta-llama/llama-3.1-8b-instruct` (predeterminado; menor precio publicado del grupo seleccionado).
5. `openai/gpt-4.1-nano`.

Fuentes oficiales: [API overview](https://openrouter.ai/docs/api_reference/overview), [Authentication](https://openrouter.ai/docs/api_reference/authentication), [Tool calling](https://openrouter.ai/docs/guides/features/tool-calling), [Parameters](https://openrouter.ai/docs/api_reference/parameters), [Get current key](https://openrouter.ai/docs/api/api-reference/api-keys/get-current-key), [Models API](https://openrouter.ai/api/v1/models).

## 3. Pruebas

### RED → GREEN

- RED backend antes de implementar checker y catálogo:
  `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-automation/clinerya-automation-infra -am -Djacoco.skip=true -Dtest=AgentSettingsConfigTest,ChannelConnectionCheckerTest -Dsurefire.failIfNoSpecifiedTests=false`
  Falló porque `ChannelConnectionChecker` no tenía constructor/configuración de OpenRouter (10 fallos esperados por API aún inexistente).
- GREEN targeted de implementación:
  `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-automation/clinerya-automation-infra -am -Djacoco.skip=true -Dtest=AgentSettingsConfigTest,ChannelConnectionCheckerTest,DeepSeekConversationModelTest,OpenRouterConversationModelTest,RoutingConversationModelTest,ChannelSettingsJsonContractTest,ChannelSettingsServiceTest -Dsurefire.failIfNoSpecifiedTests=false`
  BUILD SUCCESS, 17 tests.
- RED frontend: restauré temporalmente `AgentSelector.tsx` al HEAD y ejecuté Vitest en el contenedor frontend; fallaron las dos aserciones nuevas esperadas: la opción OpenRouter no aparecía y faltaba su aviso. Restauré la implementación.
- GREEN frontend dirigido tras restaurar: `docker run --rm --network none -v "$PWD/clinerya-frontend:/workspace" -w /workspace clinerya-impl-frontend sh -lc 'ln -s /app/node_modules /workspace/node_modules && trap "unlink /workspace/node_modules" EXIT && ./node_modules/.bin/vitest run src/modules/automation/components/AgentSelector.test.tsx'` → 1 archivo, 4/4 tests.

### Verificaciones completas

- `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-automation/clinerya-automation-infra -am -Djacoco.skip=true -Dmaven.test.failure.ignore=true` → BUILD SUCCESS. Inspección de XML Surefire: 1366 tests, 0 failures, 0 errors, 1 skipped.
- `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-automation/clinerya-automation-infra -am -Djacoco.skip=true -Dtest=ChannelConnectionCheckerTest -Dsurefire.failIfNoSpecifiedTests=false` → BUILD SUCCESS, 10/10.
- IT: `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m AUTOMATION_IT_JDBC_URL=jdbc:postgresql://localhost:55432/cf_openrouter_005517 AUTOMATION_IT_JDBC_USER=postgres AUTOMATION_IT_JDBC_PASSWORD=root; mvn -o test -pl clinerya-automation/clinerya-automation-infra -am -Djacoco.skip=true -Dtest=JdbcAgentCredentialsIT -Dsurefire.failIfNoSpecifiedTests=false` → BUILD SUCCESS, 2/2. Se aplicaron migraciones a la base temporal `cf_openrouter_005517` y se borró al terminar.
- `PATH=/home/julio_jcode/Documentos/Clinerya-wt/_briefs/pgshim:$PATH PGPORT_IT=55432 PGPASSWORD_IT=root bash tools/migrations/automation_openrouter_provider_schema_test.sh` → PASS.
- `python3 tools/migrations/check_migrations.py` → `Migraciones OK (100 archivos, 0 nuevos)`.
- `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-app -am -Djacoco.skip=true -Dtest='*ArchTest,DomainEventTopologyTest' -Dsurefire.failIfNoSpecifiedTests=false` → BUILD SUCCESS, 15 tests.
- En el contenedor offline `clinerya-impl-frontend`: `tsc -b --force && vitest run` → BUILD OK; 103 archivos de prueba, 504/504 tests. El primer intento de Vitest tuvo 2 timeouts bajo carga (502/504); el reintento completo sin carga concurrente pasó.
- `python3 -m py_compile tools/e2e/stack-pc/fake_ai.py tools/e2e/agents_telegram_e2e.py` → exit 0.
- `git diff --check` → exit 0.

## 4. No ejecutado / pedidos

- No se ejecutó E2E contra el stack, conforme a “solo editar, NO ejecutar contra el stack”; tampoco se llamaron APIs reales de Gemini, DeepSeek, OpenRouter, Telegram o Meta.
- JaCoCo fue omitido según el comando requerido (`-Djacoco.skip=true`), así que no medí el umbral de cobertura del 80 % para código nuevo.
- Se requiere la prueba humana autorizada de OpenRouter con la clave de la clínica para confirmar compatibilidad de los modelos elegidos y flujo completo por Telegram.
- Pedidos a otros frentes: ninguno. Decisión para supervisor: revisar el catálogo y su precio vigente antes de integrar; queda configurado para poder ajustarse en YAML sin cambios de código.

## 5. Mensaje de commit propuesto

`CLINYA-3 F: agrega OpenRouter como tercer agente`

RED: tests iniciales mostraron la ausencia de configuración/checker OpenRouter y el selector no ofrecía OpenRouter ni aviso. GREEN: pruebas backend targeted y completas, IT temporal, esquema, migraciones, arquitectura y frontend completo pasaron. No ejecutados: E2E del stack ni llamadas reales a proveedores; cobertura JaCoCo no medida. Catálogo consultado por GET público el 2026-12-13.
