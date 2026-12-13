# CLINYA-3 · Frente C — Telegram

## Qué hice

- `clinerya-app/src/main/resources/db/migration/V20261215_1000__automation_telegram_channel.sql`: crea ajustes por clínica para token cifrado, username, clave/secreto de webhook y verificaciones.
- `clinerya-app/src/main/resources/db/migration/V20261215_1100__automation_telegram_links.sql`: crea vínculos chat/teléfono, canal preferido y un mapa para reducir callbacks de más de 64 bytes.
- `tools/migrations/automation_telegram_schema_test.sh`: aplica las dos migraciones sobre esquema mínimo y comprueba columnas de las cuatro tablas.
- `clinerya-automation-domain/.../domain/telegram/**`: añade modelos, puertos y servicio de configuración con `MANAGE_INTEGRATIONS`, generación de credenciales, rotación del webhook, prueba y borrado; el DTO oculta el token.
- `clinerya-automation-domain/.../ports/out/ChannelSenderPort.java`: define el emisor por canal. `MetaWhatsAppSender` y el emisor de Telegram declaran `channel()` y `send(...)`; `OutboundDispatcher` usa el canal preferido y Telegram no depende de la ventana de WhatsApp ni de plantillas.
- `clinerya-automation-domain/.../service/WhatsAppWebhookService.java`: los mensajes entrantes de WhatsApp vuelven a marcar WhatsApp como canal preferido.
- `clinerya-automation-domain/.../model/ChatSummary.java`, `ChatHistoryService.java` y `clinerya-automation-infra/.../persistence/JdbcChatHistory.java`: exponen `channel`, con `WHATSAPP` por defecto.
- `clinerya-automation-infra/.../persistence/JdbcTelegramSettingsRepository.java` y `JdbcTelegramLinks.java`: persisten secretos con `FieldCipher`, asociaciones y preferencias por clínica.
- `clinerya-automation-infra/.../telegram/TelegramBotApi.java`: implementa `getMe`, `setWebhook`, `deleteWebhook`, `getWebhookInfo`, `sendMessage`, `answerCallbackQuery` y `sendPhoto`; envuelve los errores con texto fijo para que la URL con token no escape.
- `clinerya-automation-infra/.../telegram/TelegramOutboundSender.java`: envía texto, teclado en línea y QR con `sendPhoto` y texto de respaldo; registra asociaciones para callbacks largos.
- `clinerya-automation-infra/.../telegram/TelegramWebhookController.java`: valida clave, secreto en tiempo constante, rate limit, clínica activa y verificación; deduplica `update_id`, enlaza contacto solo cuando `contact.user_id == from.id`, guarda el canal y manda el mensaje al flujo normal.
- `clinerya-automation-infra/.../telegram/TelegramSettingsController.java` y `config/TelegramConfig.java`: publican rutas de ajustes y conectan beans, incluido `TelegramReadinessPort`.
- `clinerya-auth/.../SecurityConfig.java` y `JwtAuthenticationFilter.java`: permiten el webhook con una sola clave de ruta y ocultan esa clave en logs. Sus pruebas nuevas verifican también que una ruta con segmentos extra pida sesión.
- `AutomationConfig.java`: conecta el despacho con ambos emisores; las pruebas previas de Meta/WhatsApp continúan pasando.

## Referencia oficial confirmada

Consulté [Telegram Bot API](https://core.telegram.org/bots/api). Confirmé el formato HTTPS `/bot<TOKEN>/<método>` y las entradas JSON `ok/result`; `getMe` comprueba el token; `setWebhook` admite `secret_token` de 1–256 caracteres `[A-Za-z0-9_-]` y Telegram lo reenvía en `X-Telegram-Bot-Api-Secret-Token`; `deleteWebhook` elimina la integración y `getWebhookInfo` devuelve la URL. `Update.update_id` permite descartar repeticiones; `sendMessage` acepta `reply_markup`; `callback_data` admite 1–64 bytes; `sendPhoto` acepta `multipart/form-data` y pies de hasta 1024 caracteres. `KeyboardButton.request_contact` comparte el teléfono en chats privados. `CallbackQuery` lleva `id`, `from`, `message` y `data`; el contacto tiene el identificador del usuario usado por la validación de propiedad.

## Pruebas

- **ROJO de migraciones:** antes de añadir los SQL, `PATH=/home/julio_jcode/Documentos/Clinerya-wt/_briefs/pgshim:$PATH PGPORT_IT=55432 PGPASSWORD_IT=root tools/migrations/automation_telegram_schema_test.sh` falló porque no existía `V20261215_1000__automation_telegram_channel.sql`.
- **VERDE de migraciones:** el mismo comando pasa después de añadir ambos SQL; el resultado fue `PASS: esquema de Telegram, vínculos y canal preferido validado.` También recreé `cc_telegram` con `/home/julio_jcode/Documentos/Clinerya-wt/_briefs/mkdb.sh cc_telegram "$PWD"`; terminó `db cc_telegram lista`.
- **ROJO de seguridad:** `mvn -o test -pl clinerya-auth/clinerya-auth-infra -am -Djacoco.skip=true -Dtest='SecurityConfigTest,JwtAuthenticationFilterLogPathTest' -Dsurefire.failIfNoSpecifiedTests=false` produjo 2 fallos esperados: 401 en webhook Telegram y clave visible en `loggablePath`.
- **VERDE de seguridad:** el mismo comando, tras el cambio, pasó con 15 tests y 0 fallos.
- **Prueba de envío por canal:** `mvn -o test -pl clinerya-automation/clinerya-automation-domain -am -Djacoco.skip=true -Dtest=OutboundDispatcherTest -Dsurefire.failIfNoSpecifiedTests=false` pasó con 15 tests; incluye despacho Telegram sin ventana WhatsApp.
- **Cliente Telegram local:** `TelegramBotApiTest` usa `HttpServer` falso para `getMe`, `setWebhook`, `sendMessage` y `sendPhoto`; verifica JSON/multipart y que el error no muestre el token. Quedó en verde con 3 tests dentro de la suite completa de infraestructura.
- **Suite completa de automatización y WhatsApp:** `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-automation/clinerya-automation-infra -am -Djacoco.skip=true` terminó `BUILD SUCCESS`; dominio: 518 tests, infraestructura: 146, ambos con 0 fallos.
- **Suite completa de auth:** `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-auth/clinerya-auth-infra -am -Djacoco.skip=true` terminó `BUILD SUCCESS`; auth-infra: 46 tests, 0 fallos.
- **Arquitectura obligatoria:** `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-app -am -Djacoco.skip=true -Dtest='*ArchTest,DomainEventTopologyTest' -Dsurefire.failIfNoSpecifiedTests=false` terminó `BUILD SUCCESS`; 15 tests, 0 fallos.
- `git diff --check` terminó con código 0. `python3 tools/migrations/check_migrations.py` mostró `Migraciones OK (97 archivos, 0 nuevos)`; el script cuenta migraciones registradas por git, mientras que `mkdb.sh` sí aplicó las migraciones nuevas sin añadirlas al índice.

## No ejecutado

- No corrí pruebas `*IT` ni el controlador de webhook en un servidor de aplicación; el servidor falso local cubre las llamadas salientes requeridas, no el recorrido HTTP completo de entrada.
- No pude medir el 80 % de cobertura: los comandos prescritos usan `-Djacoco.skip=true`.
- No contacté servicios reales de Telegram, Meta, Gemini o DeepSeek.

## Pedidos a otros frentes / decisiones para el supervisor

- No tengo pedidos de cambios a A, B o D.
- Revisar si `telegram_callback_options` necesita limpieza periódica: las asociaciones de opciones largas no tienen TTL en este frente.

## Mensaje de commit propuesto

**Título:** `CLINYA-3 telegram: agrega canal Telegram para pacientes`

**Cuerpo:**

```text
RED: el schema test no encontraba V20261215_1000 y los tests de auth devolvían 401 y exponían la clave del webhook.
GREEN: migraciones y schema test, despacho por canal, API Telegram simulada con HttpServer, suites de automation/auth y ArchTest pasan.
No ejecutados: IT del webhook HTTP completo y cobertura JaCoCo (skip prescrito).
```
