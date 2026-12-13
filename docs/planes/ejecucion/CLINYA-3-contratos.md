# CLINYA-3 · Agentes de IA (Gemini, DeepSeek y OpenRouter) y canal Telegram · Contratos comunes

**Actualización frente F (2026-12-13):** ahora hay tres agentes, en el orden GEMINI, DEEPSEEK, OPENROUTER; OpenRouter emplea Chat Completions y exige aviso de transferencia de datos a proveedores de modelos.

Vinculante para los cuatro frentes. Rama de integración `CLINYA-3-agentes-telegram` (sobre `CLINYA-2-pc`).
Fecha de verificación de los datos externos: 2026-12-13 (documentación oficial).

## 1. Qué se construye

1. **Agentes.** Lista «Seleccionar agente» con **Gemini** y **DeepSeek**. Al elegir uno aparece **su** lista de modelos
   (cada agente tiene la suya; nunca se mezclan) y el campo de su clave de API. Reemplaza al campo de texto libre del modelo.
2. **Canales.** «Agregar canal»: **WhatsApp** o **Telegram**. Una clínica puede tener uno o los dos.
3. El asistente (`enabled`) solo se activa con un agente activo verificado y al menos un canal verificado.

Fuera de alcance de esta entrega: Telegram para médicos (el canal del médico sigue siendo WhatsApp), el intérprete de
intención heredado `GeminiIntentInterpreter` (no está cableado en producción; queda solo-Gemini y sin tocar), cobros reales.

## 2. Datos externos verificados (no los cambies de memoria)

- **DeepSeek** (`https://api.deepseek.com`, formato OpenAI `/chat/completions`, `Authorization: Bearer`): modelos
  `deepseek-flash` (por defecto) y `deepseek-v4-pro`; ambos con *Tool Calls*, soportan modo normal y *thinking* (por defecto
  *thinking*; ver «Thinking Mode» y «Tool Calls» en api-docs.deepseek.com para pasar `reasoning_content` entre llamadas o
  desactivarlo). Los nombres `deepseek-chat`/`deepseek-reasoner` están retirados.
- **Gemini** (`https://generativelanguage.googleapis.com`, `x-goog-api-key`): catálogo vigente de modelos de texto:
  `gemini-4-hydrogen` (por defecto), `gemini-4-neon`, `gemini-4-carbon`, `gemini-3.8-flash`, `gemini-3.5-flash-lite`.
  **`gemini-2.5-flash` (valor por defecto actual del código) está deprecado**: Google lo redirige a `gemini-3.5-flash-lite`.
  El soporte de *function calling* de los modelos `gemini-4-*` no se pudo probar sin una clave real: queda como pendiente de
  la prueba humana con clave de la clínica; no lo declares verificado.
- **Telegram Bot API** (`https://api.telegram.org/bot<TOKEN>/<método>`): `getMe`, `setWebhook` (`secret_token` 1–256 caracteres
  `[A-Za-z0-9_-]`; Telegram lo reenvía en la cabecera `X-Telegram-Bot-Api-Secret-Token`), `deleteWebhook`, `getWebhookInfo`,
  `sendMessage` con `reply_markup` (teclado en línea: `callback_data` de 1–64 **bytes**), `answerCallbackQuery`, `sendPhoto`
  (multipart; pie de foto ≤ 1024), teclado de respuesta con `KeyboardButton.request_contact`; el mensaje `contact` trae
  `user_id`. Lee la referencia oficial en core.telegram.org/bots/api antes de implementar.
- **El token del bot va dentro de la URL** de la API de Telegram: ninguna URL, excepción, log ni informe puede contenerlo.

## 3. Catálogo de agentes y modelos (en configuración, no en constantes)

`application.yml` (lo edita **solo el frente A**):

```yaml
app:
  automation:
    agents:
      gemini:
        default-model: gemini-4-hydrogen
        requires-data-notice: false
        models:
          - {id: gemini-4-hydrogen, name: "Gemini 4 Hydrogen"}
          - {id: gemini-4-neon, name: "Gemini 4 Neon"}
          - {id: gemini-4-carbon, name: "Gemini 4 Carbon"}
          - {id: gemini-3.8-flash, name: "Gemini 3.8 Flash"}
          - {id: gemini-3.5-flash-lite, name: "Gemini 3.5 Flash-Lite"}
      deepseek:
        default-model: deepseek-flash
        requires-data-notice: true
        models:
          - {id: deepseek-flash, name: "DeepSeek Flash"}
          - {id: deepseek-v4-pro, name: "DeepSeek V4 Pro"}
```

Un modelo guardado que ya no esté en el catálogo (p. ej. `gemini-2.5-flash` de clínicas existentes) **sigue funcionando** y se
devuelve con `modelListed: false`; la API solo acepta guardar modelos del catálogo del agente elegido.

Tipos comunes ya creados (commit F0, `clinerya-automation-domain`, paquete `domain.agent`): `AgentProvider`, `AgentCredentials`,
`AgentCredentialsPort`, `AgentModelOption`, `AgentDescriptor`, `AgentCatalogPort`; y
`ChannelConnectionCheckPort.checkAgent(provider, key, model)` (por defecto solo Gemini). Los adaptadores de Gemini ya leen sus
credenciales por `AgentCredentialsPort`; el puente temporal `LegacyGeminiCredentials` lo reemplaza el frente A.
El frente A puede **añadir** `requiresDataNotice` a `AgentDescriptor` (nadie más lo construye).

## 4. Reparto de archivos (nadie edita archivos ajenos; pide en tu informe)

| Frente | Es dueño de |
|---|---|
| **A · ajustes de agentes** | `domain/model/ChannelSettings*`, `domain/service/ChannelSettingsService`, `domain/ports/in|out` de ajustes (`ManageChannelSettingsUseCase`, `ChannelSettingsRepositoryPort`, `ChannelSettingsAuditPort`), `domain/agent/Agent{Descriptor,Catalog…}` (extensiones), `infra/adapters/out/persistence/JdbcChannelSettings*`, nuevo `JdbcAgentCredentialsRepository`, `infra/adapters/in/web/ChannelSettingsController`, `infra/config/TransactionalChannelSettingsUseCase`, **nueva** `infra/config/AgentSettingsConfig`, `LegacyGeminiCredentials` (se borra), migración `V20261215_0900__automation_agent_credentials.sql`, `application.yml` (bloque `app.automation.agents`), `tools/migrations/automation_agent_credentials_schema_test.sh` |
| **B · proveedores** | `infra/adapters/out/deepseek/**` (nuevo), `infra/adapters/out/gemini/GeminiConversationModel` (+ test), `infra/adapters/out/connection/ChannelConnectionChecker` (+ test; `checkAgent` para DeepSeek y Gemini), **nueva** `infra/config/AgentProvidersConfig` (beans: `RoutingConversationModel`, DeepSeek) y el cambio mínimo en `AutomationConfig` para que `ConversationAgent` use el enrutador |
| **C · Telegram** | todo lo nuevo de Telegram: `domain/**/telegram`, `infra/adapters/**/telegram`, **nueva** `infra/config/TelegramConfig`, sus migraciones `V20261215_1000__automation_telegram_channel.sql` y `V20261215_1100__automation_telegram_links.sql`, la generalización del envío saliente (`OutboundDispatcher`, `WhatsAppSenderPort` → emisor por canal, `MetaWhatsAppSender` adaptado), el procesamiento entrante común, `clinerya-auth` `SecurityConfig` (ruta pública de Telegram) y `JwtAuthenticationFilter` (ocultar la clave en logs, como Pey), el campo `channel` en el resumen de chats, `tools/migrations/automation_telegram_schema_test.sh` |
| **D · frontend** | todo `clinerya-frontend/**` |

Archivos compartidos mínimos: `AutomationConfig.java` solo lo tocan B (línea del modelo del agente) y C (línea del emisor/despacho);
cambios mínimos y localizados. Cada frente añade su propia clase `@Configuration` en vez de crecer `AutomationConfig`.
Variables de entorno de URL base (solo para pruebas; por defecto el servicio real): `DEEPSEEK_BASE_URL`
(`app.automation.deepseek.base-url`, B), `TELEGRAM_BASE_URL` (`app.automation.telegram.base-url`, C), `GEMINI_BASE_URL` (existe).
B y C las leen con `@Value` con valor por defecto (no editan `application.yml`).

## 5. Contrato JSON (A implementa, D consume)

Base: `/api/v1/clinics/{clinicId}/automation/settings`. Permiso `MANAGE_INTEGRATIONS` para escribir; la lectura sigue la regla actual.

`GET /settings` → `ChannelSettingsView` (campos de WhatsApp y del asistente como hoy: `whatsappPhoneNumberId`,
`whatsappBusinessAccountId`, `accessTokenHint`, `appSecretHint`, `webhookPath`, `verifyToken`, `whatsappVerifiedAt`, plantillas,
`promptMode`, `customPrompt`, `defaultPrompt`, `chatRetentionMonths`, `enabled`, `missingToEnable`) **sin** `geminiApiKeyHint`,
`geminiModel`, `geminiVerifiedAt`, y **con**:

```json
{
  "activeAgent": null,
  "agents": [
    {"provider": "GEMINI", "displayName": "Gemini", "defaultModel": "gemini-4-hydrogen",
     "models": [{"id": "gemini-4-hydrogen", "displayName": "Gemini 4 Hydrogen"}],
     "hasApiKey": true, "apiKeyHint": "…ABCD", "model": "gemini-4-hydrogen", "modelListed": true,
     "verifiedAt": "2026-12-15T10:00:00", "requiresDataNotice": false, "dataNoticeAcceptedAt": null},
    {"provider": "DEEPSEEK", "displayName": "DeepSeek", "defaultModel": "deepseek-flash", "models": [...],
     "hasApiKey": false, "apiKeyHint": null, "model": null, "modelListed": true, "verifiedAt": null,
     "requiresDataNotice": true, "dataNoticeAcceptedAt": null}
  ]
}
```

`activeAgent`: `"GEMINI"`, `"DEEPSEEK"` o `null` (clínica nueva: se muestra el placeholder «Seleccionar agente»). Siempre exactamente
2 elementos en `agents`, en el orden `GEMINI`, `DEEPSEEK`. `apiKeyHint` es solo la terminación; la clave nunca se devuelve.

- `PUT /settings/agent` cuerpo `{"provider":"DEEPSEEK","model":"deepseek-flash","apiKey":"…"?,"acceptDataNotice":true?}` → vista completa.
  `apiKey` ausente conserva la guardada. `model` debe pertenecer al catálogo del agente (400 en español si no). Para un agente con
  `requiresDataNotice`, la primera vez exige `acceptDataNotice:true` (400 si no) y guarda `dataNoticeAcceptedAt`. Elegir el agente
  activo y cambiar su clave o modelo **apaga** el asistente (`enabled=false`) y borra `verifiedAt` de ese agente (regla D4 actual).
  Cambiar el agente activo también lo apaga. Se conservan las claves de ambos agentes (D6).
- `DELETE /settings/secrets/{kind}` con `kind` ∈ `WHATSAPP_ACCESS_TOKEN | WHATSAPP_APP_SECRET | GEMINI_API_KEY | DEEPSEEK_API_KEY`.
  Quitar la clave del agente activo apaga el asistente.
- `PUT /settings/gemini` **se elimina** (el frente D deja de usarlo).
- `POST /settings/test-connection` → `{"whatsappTested":true,"whatsappOk":true,"whatsappDetail":"…","agentProvider":"GEMINI",
  "agentOk":true,"agentDetail":"…"}`. WhatsApp se prueba solo si tiene credenciales (`whatsappTested=false` si no). El agente probado es
  el activo (400 si no hay agente activo). Actualiza `verifiedAt` del agente y de WhatsApp.
- `PUT /settings/enabled` `{enabled}`: para activar exige **agente activo verificado** y **al menos un canal verificado**
  (WhatsApp o Telegram); `missingToEnable` lista en español lo que falta («elegir un agente de IA», «probar la conexión de DeepSeek»,
  «conectar WhatsApp o Telegram»…). A consulta Telegram con el puerto `TelegramReadinessPort` (§7).
- Auditoría: acciones nuevas `AGENT_UPDATED`, `AGENT_NOTICE_ACCEPTED`; nunca valores secretos.

## 6. Contrato JSON de Telegram (C implementa, D consume)

Base: `/api/v1/clinics/{clinicId}/automation/settings/telegram`, permiso `MANAGE_INTEGRATIONS` (lectura como WhatsApp).

`TelegramSettingsView`:
`{"configured":false,"botTokenHint":null,"botUsername":null,"webhookPath":null,"webhookRegistered":false,"verifiedAt":null,"webhookVerifiedAt":null}`

- `GET ""` → vista.
- `PUT /credentials` `{"botToken":"…"}`: valida con `getMe`, guarda cifrado el token y el `@usuario`, genera la clave de URL
  (43 caracteres base64url aleatorios) y el secreto del webhook, borra verificaciones. 400 si Telegram rechaza el token
  (mensaje fijo, sin el cuerpo del proveedor).
- `POST /connect`: registra el webhook (`setWebhook` con `secret_token` y la URL pública `webhookPath` + origen configurado) → vista.
- `POST /test-connection` → `{"ok":true,"detail":"@mi_bot conectado y con webhook activo"}`; actualiza `verifiedAt`.
- `POST /webhook-key`: rota la clave de URL y vuelve a registrar el webhook (si Telegram falla, no cambia nada).
- `DELETE ""`: `deleteWebhook` + borra token, secreto y clave.
- Público: `POST /api/v1/public/telegram/webhook/{webhookKey}`: 404 genérico si la clave no existe; 401 si falta/difiere la cabecera
  `X-Telegram-Bot-Api-Secret-Token` (comparación en tiempo constante); 200 vacío si se acepta (también para tipos de actualización
  ignorados); respeta `enabled` y `verifiedAt` de la clínica; deduplica por `update_id` (ledger de entrantes existente).

Chats: `ChatSummary` (lista de chats) añade `"channel": "WHATSAPP" | "TELEGRAM"` (por defecto `WHATSAPP`).

## 7. Diseño de Telegram (C)

- Identidad: el paciente se identifica por teléfono (las 10 tablas siguen usando `phone`). Un `chat_id` desconocido recibe un mensaje
  con un teclado `request_contact`. Al llegar el `contact`, se acepta **solo si `contact.user_id == from.id`**; el teléfono se
  normaliza igual que el de WhatsApp (solo dígitos) y se guarda en `automation.telegram_links(clinic_id, chat_id, phone,
  linked_at)` (PK `clinic_id, chat_id`; único `clinic_id, phone`). Tras vincular, los mensajes entran al flujo normal del agente
  como `InboundMessage` con ese teléfono.
- Canal preferido por contacto: tabla `automation.contact_channels(clinic_id, phone, channel, updated_at)` (PK `clinic_id, phone`);
  cada mensaje entrante (WhatsApp o Telegram) actualiza el canal; el despacho saliente elige emisor según este canal (por defecto
  WhatsApp). Telegram no tiene ventana de 24 h ni plantillas: se envía texto siempre. Botones → teclado en línea (`callback_data`
  = id de la opción, máx. 64 bytes; si no cabe, se acorta con un mapa guardado). `OutboundReply` con imagen (QR de cobro) →
  `sendPhoto` con pie ≤ 1024 y, si falla, el texto de respaldo.
- Generalizar `WhatsAppSenderPort` sin romper WhatsApp: puerto de emisor por canal (`channel()`, `send(...)`), `MetaWhatsAppSender`
  como adaptador y un adaptador de Telegram; todas las pruebas actuales de WhatsApp deben seguir verdes.
- Seguridad: token y secreto cifrados con `FieldCipher` (patrón de `JdbcChannelSettingsRepository`), nunca en logs ni excepciones
  (envolver y sanear los errores de red, que incluyen la URL), clave de URL aleatoria y rotable, tiempo constante, límite de
  peticiones (`WebhookRateLimiter`), aislamiento por clínica (el `chat_id` solo vale dentro de la clínica de la clave de URL).
- `TelegramReadinessPort` (domain, ya creado en el commit F0): `boolean isVerified(UUID clinicId)`; lo implementa C; A tiene un
  respaldo `@ConditionalOnMissingBean` que devuelve `false`.

## 8. Migraciones asignadas (nombre exacto) y reglas

- A: `V20261215_0900__automation_agent_credentials.sql`: tabla `automation.clinic_agent_credentials(clinic_id uuid, provider varchar(20),
  api_key_enc text, model varchar(60), verified_at timestamp, notice_accepted_at timestamp, updated_by uuid, updated_at timestamp,
  PK(clinic_id, provider))`, columna `clinic_channel_settings.active_agent varchar(20) NULL` con CHECK de valores, y relleno desde las
  columnas `gemini_*` (activo = `GEMINI` si la clínica ya tenía clave). Las columnas `gemini_*` se conservan sin lectura (expandir/contraer).
- C: `V20261215_1000__automation_telegram_channel.sql` (`automation.clinic_telegram_settings`) y `V20261215_1100__automation_telegram_links.sql`
  (`telegram_links`, `contact_channels`).
- Encabezado de cada migración: objetivo, objetos, reversión (como `V20261214_*`); sin llaves foráneas entre módulos; `check_migrations.py` en verde.

## 9. Reglas comunes de calidad

TDD con ROJO observado; ≥ 80 % del código nuevo; mensajes al usuario en español; sin secretos ni PII en logs, errores, auditoría ni informes;
secretos de prueba inventados (`gemini_test_…`, `deepseek_test_…`, `123456:TEST-…`); permisos con las reglas de `PermissionEnforcementArchTest`;
PostgreSQL de prueba solo con bases temporales con tu prefijo; ITs con `AUTOMATION_IT_JDBC_URL`.
