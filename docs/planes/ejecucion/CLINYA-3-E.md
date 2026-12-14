# CLINYA-3 · Frente E

## 1. Cambios realizados

- `tools/e2e/stack-pc/compose.real.yml`: override que dirige DeepSeek, Gemini y Telegram a sus hosts reales y requiere `PUBLIC_BASE_URL` HTTPS.
- `tools/e2e/README.md`: instrucciones para abrir ngrok, recrear solo el backend en modo real, advertencia sobre claves ingresadas en pantalla y retorno a los dobles locales.
- `TelegramSettingsService.java`: `connect` y `rotateWebhookKey` validan HTTPS, host con punto y excluyen localhost y direcciones IPv4 privadas/locales antes de invocar al puerto del bot.
- `TelegramBotPort.java`: excepción de dominio tipada con flag `rejected`; mensaje y `toString` no retienen secretos.
- `TelegramBotApi.java`: separa respuestas rechazadas (`401`, `404`, `ok:false`) de fallos de red/servidor; los errores se sustituyen sin conservar URL ni respuesta.
- Tests de `TelegramSettingsService` y `TelegramBotApi`: origen público, orígenes inválidos, token rechazado, `500`, respuesta `ok:false`, token no filtrado y servidor cerrado.
- `TelegramChannelCard.tsx` y `AgentSelector.tsx`: muestran `ApiClientError.message` si está presente; usan el texto genérico para otras excepciones. `WhatsAppAssistantCard.tsx` ya muestra `agentDetail` y usa `getFriendlyError` en fallos, así que solo agregué una aserción de prueba para ese detalle.
- Tests Vitest vecinos: mensajes seguros del backend visibles y detalle de conexión del agente visible.

## 2. Pruebas y resultados (ROJO → VERDE)

- ROJO Java: `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-automation/clinerya-automation-infra -am -Djacoco.skip=true -Dtest=TelegramSettingsServiceTest,TelegramBotApiTest -Dsurefire.failIfNoSpecifiedTests=false` se detuvo en `testCompile`: las pruebas referían `TelegramBotPort.TelegramBotException`, aún no implementada.
- ROJO frontend observado con los catch genéricos originales: `docker run --rm --entrypoint sh -v $PWD/clinerya-frontend/src:/app/src:ro clinerya-impl-frontend -c 'node node_modules/vitest/vitest.mjs run src/modules/automation/components/TelegramChannelCard.test.tsx src/modules/automation/components/AgentSelector.test.tsx --maxWorkers=2 --testTimeout=15000'` falló en 2 pruebas porque se mostraban los textos genéricos en vez del mensaje API.
- VERDE backend completo: `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-automation/clinerya-automation-infra -am -Djacoco.skip=true` → `BUILD SUCCESS`; módulos completos, incluyendo automatización infra (168 pruebas, 0 fallos).
- VERDE arquitectura obligatoria: `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-app -am -Djacoco.skip=true -Dtest='*ArchTest,DomainEventTopologyTest' -Dsurefire.failIfNoSpecifiedTests=false` → `BUILD SUCCESS`, 15 pruebas y 0 fallos.
- VERDE frontend obligatorio: `docker run --rm --entrypoint sh -v $PWD/clinerya-frontend/src:/app/src:ro clinerya-impl-frontend -c 'node node_modules/typescript/bin/tsc -b --force && node node_modules/vitest/vitest.mjs run --maxWorkers=2 --testTimeout=15000'` → TypeScript y Vitest correctos, 103 archivos y 503 pruebas aprobados.
- Compose con URL de ejemplo: `CLINERYA_PC_SOURCE=/home/julio_jcode/Documentos/Clinerya-wt/CLINYA-3-e-modo-real PUBLIC_BASE_URL=https://ejemplo.invalid docker compose --env-file /dev/null -f compose.yml -f compose.real.yml config` → éxito; `backend` mostró `DEEPSEEK_BASE_URL=https://api.deepseek.com`, `GEMINI_BASE_URL=https://generativelanguage.googleapis.com`, `TELEGRAM_BASE_URL=https://api.telegram.org` y `APP_PUBLIC_BASE_URL=https://ejemplo.invalid`.
- Compose sin URL: `env -u PUBLIC_BASE_URL CLINERYA_PC_SOURCE=/home/julio_jcode/Documentos/Clinerya-wt/CLINYA-3-e-modo-real docker compose --env-file /dev/null -f compose.yml -f compose.real.yml config` → salida 1: `PUBLIC_BASE_URL is missing a value: Indica la URL https pública (ngrok) del backend`.

## 3. No ejecutado

- No se llamó a Gemini, DeepSeek, Telegram ni Meta reales; no se usaron claves reales ni se levantó/recreó ningún servicio de Compose.
- No se inició ngrok ni se hizo una prueba manual con una clínica. El modo real quedó comprobado solo con `docker compose config`.
- No se necesitó crear base temporal: no se tocaron migraciones ni se ejecutaron pruebas de integración con PostgreSQL.

## 4. Pedidos a otros frentes / decisiones

- Sin pedidos de código a otros frentes.
- La persona que realice la prueba manual debe usar la URL HTTPS actual de ngrok en `PUBLIC_BASE_URL`; las claves se ingresan únicamente en la pantalla.

## 5. Mensaje de commit propuesto

**Título:** `CLINYA-3 E: habilita modo real y mejora errores de Telegram`

**Cuerpo:**

```text
RED: añadí pruebas de HTTPS público y clasificación del error del bot; Maven encontró la excepción tipada ausente. Las pruebas frontend fallaron con los catch genéricos al esperar el mensaje API.
GREEN: backend de automatización completo, arquitectura y frontend (TypeScript + 503 pruebas) pasan. compose config resuelve los hosts reales y exige PUBLIC_BASE_URL.
No ejecutado: llamadas a servicios reales, ngrok ni prueba manual con claves de clínica.
```
