# CLINYA-3 · Frente B — Proveedores de IA

## 1. Cambios

- `clinerya-automation-infra/src/main/java/com/jclinical/automation/infra/adapters/out/deepseek/DeepSeekConversationModel.java`: nuevo adaptador Chat Completions por clínica, traducción de mensajes y herramientas OpenAI, modo thinking desactivado, `tool_choice=auto`, separación de burbujas, reintento único para 429/5xx y errores HTTP/redactados localmente sin incluir cuerpo ni clave.
- `clinerya-automation-infra/src/main/java/com/jclinical/automation/infra/adapters/out/deepseek/RoutingConversationModel.java`: selecciona Gemini o DeepSeek usando el proveedor de `AgentCredentialsPort.findActive`; falla en español si no hay agente activo.
- `clinerya-automation-infra/src/main/java/com/jclinical/automation/infra/config/AgentProvidersConfig.java`: publica los adaptadores y el router. El bean de credenciales puente usa `@ConditionalOnMissingBean` y permite que el frente A lo sustituya.
- `clinerya-automation-infra/src/main/java/com/jclinical/automation/infra/config/AutomationConfig.java`: cambia `ConversationAgent` para recibir el router y configura `DEEPSEEK_BASE_URL` también en la comprobación de conexión.
- `clinerya-automation-infra/src/main/java/com/jclinical/automation/infra/adapters/out/connection/ChannelConnectionChecker.java`: implementa `checkAgent` para DeepSeek con `GET /models` y cabecera Bearer; el resultado se forma localmente y acepta respuesta HTTP 200.
- Pruebas nuevas: `DeepSeekConversationModelTest`, `RoutingConversationModelTest`; ampliadas `ChannelConnectionCheckerTest` y `GeminiConversationModelTest` para probar formato, selección de proveedor, reintentos y ausencia de filtración de cuerpos simulados.

Documentación pública consultada: [Your First API Call](https://api-docs.deepseek.com/), [Tool Calls](https://api-docs.deepseek.com/guides/tool_calls/), [Thinking Mode](https://api-docs.deepseek.com/guides/thinking_mode/), [Chat Completions](https://api-docs.deepseek.com/api/create-chat-completion/), [Models & Pricing](https://api-docs.deepseek.com/quick_start/pricing/) y [List Models](https://api-docs.deepseek.com/api/list-models/). Chat Completions permite `thinking: {"type":"disabled"}`; por eso el agente no necesita retener `reasoning_content`. La documentación define `tool_calls` en el mensaje assistant y un mensaje `tool` por cada resultado con `tool_call_id`; las declaraciones usan tipos JSON-Schema en minúscula.

## 2. Pruebas

- **ROJO observado** — `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-automation/clinerya-automation-infra -am -Djacoco.skip=true -Dtest=DeepSeekConversationModelTest -Dsurefire.failIfNoSpecifiedTests=false`: compilación de pruebas falló porque `DeepSeekConversationModel` todavía no existía.
- **VERDE dirigido** — `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-automation/clinerya-automation-infra -am -Djacoco.skip=true -Dtest=DeepSeekConversationModelTest,RoutingConversationModelTest,ChannelConnectionCheckerTest,GeminiConversationModelTest -Dsurefire.failIfNoSpecifiedTests=false`: BUILD SUCCESS, 22 pruebas, 0 fallos / errores.
- **VERDE módulo completo** — `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-automation/clinerya-automation-infra -am -Djacoco.skip=true`: BUILD SUCCESS para todo el reactor hasta `clinerya-automation-infra`.
- **VERDE arquitectura** — `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-app -am -Djacoco.skip=true -Dtest='*ArchTest,DomainEventTopologyTest' -Dsurefire.failIfNoSpecifiedTests=false`: BUILD SUCCESS, 15 pruebas, 0 fallos / errores.
- `git diff --check`: sin errores.
- JaCoCo fue omitido según el comando offline especificado (`-Djacoco.skip=true`), así que no se generó un porcentaje medido de cobertura.

## 3. No ejecutado

- No hubo llamadas a DeepSeek ni Gemini reales. Todas las interacciones HTTP de pruebas usan `MockRestServiceServer`.
- No ejecuté migraciones ni pruebas PostgreSQL: este frente no añade cambios de base de datos.
- No validé con claves reales el function calling en los modelos Gemini catalogados; se mantiene como prueba humana pendiente del contrato común.

## 4. Pedidos a otros frentes / decisiones

- **Frente A:** publicar el bean real de `AgentCredentialsPort` leyendo las credenciales activas por clínica. El fallback temporal de esta rama expone las columnas heredadas solo como Gemini; A debe reemplazarlo y retirar `LegacyGeminiCredentials` según el contrato.
- El router y el adaptador DeepSeek esperan que `findActive` devuelva las credenciales del proveedor actualmente activo y que `find(clinicId, provider)` devuelva las credenciales guardadas de ese agente.

## 5. Mensaje de commit propuesto

`CLINYA-3 B: enruta agentes Gemini y DeepSeek por clínica`

RED: prueba de DeepSeek falló al faltar el adaptador. GREEN: adaptador, router, comprobación de conexión y pruebas de Gemini/DeepSeek; pasan las 22 pruebas dirigidas, el módulo completo y las pruebas de arquitectura. No ejecutado: llamadas reales, PostgreSQL y medición JaCoCo (omitida por `-Djacoco.skip=true`).
