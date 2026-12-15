# CLINYA-2 · Credenciales de Pey por clínica (API key + webhook) — plan

Estado: **borrador para aprobación, sin código escrito**. Extiende el plan v4.19 (`plan-clinya-2-v4.md`).
Objetivo: cada clínica registra **su API key de Pey y el secreto de su webhook** y Clinerya se conecta con Pey a
nombre de esa clínica, sin variables de entorno globales.

## 1. Situación actual (verificada en el código)

| Pieza | Hoy | Problema |
|---|---|---|
| API key | Una sola, `app.payments.pey.api-key` (env). `PeyClientConfiguration` crea **un** `PeyClient` singleton. | Todas las clínicas cobrarían en la misma cuenta de Pey. |
| Secreto del webhook | Uno solo, `app.payments.pey.webhook.secret` (env), leído en `PeyWebhookConfig`. | Pey firma con un secreto **por API key**; con claves distintas la firma no validaría. |
| URL del webhook | Una sola: `/api/v1/public/payments/pey/webhook`. | No identifica a la clínica; la bandeja (`pey_webhook_inbox`) no guarda `clinic_id`. |
| Cuenta por clínica | `payments.clinic_pey_accounts` (`pey_account_ref`, `cash_bank_account_id`, `api_key_ref` sin uso). Sin API ni pantalla: solo SQL. | No hay forma de configurarlo desde la app. |
| Quién llama a Pey | `CodiIssuanceService` (ya conoce `intent.clinicId()`) y `PaymentJobsService.getCharge` (idem). | Ambos reciben el cliente ya construido; hay que pedirlo por clínica. |
| Patrón a copiar | WhatsApp: `ChannelSettingsService` + `JdbcChannelSettingsRepository` (secretos con `FieldCipher`), `webhook_key` en la URL, `requireManage`, auditoría, `test-connection`, tarjeta `WhatsAppAssistantCard` en Ajustes. | — |

Hechos de Pey que condicionan el diseño (spike B3): autenticación `Bearer <API key>`; **solo producción**; el webhook se
configura en el portal **por API key** (una URL por key) y se firma con Standard Webhooks (`whsec_...`); el payload trae
`apiKeyId`; no hay consulta por referencia comercial.

## 2. Diseño propuesto

### 2.1 Almacenamiento (Payments, migración nueva)
- Ampliar `payments.clinic_pey_accounts` (una fila por clínica, mismo ciclo de vida) con: `api_key_enc`,
  `webhook_secret_enc` (ambos cifrados con `FieldCipher`, como WhatsApp), `webhook_key` (aleatorio, único, va en la URL),
  `api_key_fingerprint` (SHA-256 de la key, **índice único**: una misma API key no puede estar en dos clínicas, porque
  el enrutado del webhook y las cuentas se mezclarían), `connection_verified_at`, `webhook_verified_at`,
  `updated_by`, `updated_at`.
- `pey_account_ref` pasa a **opcional** (si falta se emite sin `bankAccountId` y Pey usa la cuenta CoDi de la key).
  `cash_bank_account_id` sigue obligatorio para activar. `api_key_ref` se retira (nunca se usó).
- Las claves **nunca** salen por la API ni a logs; `PeyApiKey` ya redacta su `toString`.

### 2.2 Salida: cliente de Pey por clínica
- Nuevo puerto de dominio `PeyClientProvider.forClinic(clinicId)` que devuelve un `PeyClient` con la key descifrada de
  esa clínica (misma base URL y timeouts globales). Caché corta con invalidación al cambiar/borrar la key.
- `CodiIssuanceService` y `PaymentJobsService` piden el cliente con `intent.clinicId()`. Sin credenciales →
  `PeyAccountNotConfiguredException` (emisión fallida limpia, **nunca `UNKNOWN`**: no se llegó a llamar a Pey).
- `HttpPeyClient` no cambia; solo se construye por clínica.

### 2.3 Entrada: webhook por clínica
- Nueva URL `POST /api/v1/public/payments/pey/webhook/{webhookKey}` (clave aleatoria larga, como WhatsApp). La clave
  resuelve la clínica → se descifra **su** secreto → se verifica la firma. Clave desconocida → 404 genérico.
- La bandeja guarda `clinic_id` (columna nueva, nullable para filas históricas).
- **Control anti-suplantación (nuevo y necesario):** `WebhookProcessingService` debe exigir que el intent al que apunta
  el webhook pertenezca a la **misma clínica** de la bandeja; si no, el webhook se descarta y se abre caso de revisión.
  Sin esto, una clínica con firma válida podría referirse a un intent de otra.
- Primer webhook válido recibido marca `webhook_verified_at` (única forma de confirmar el secreto, Pey no tiene "ping").
- URL global antigua: se mantiene **solo si** el secreto de entorno está definido (compatibilidad/E2E) y marcada como
  obsoleta; ver decisión D1.

### 2.4 API de configuración (Payments, patrón WhatsApp)
`/api/v1/clinics/{clinicId}/payments/pey/settings`
- `GET` → vista sin secretos: `hasApiKey`, `hasWebhookSecret`, URL del webhook completa (usa la URL pública ya
  configurada para WhatsApp), `connectionVerifiedAt`, `webhookVerifiedAt`, `active`, cuenta y cuenta bancaria CoDi.
- `PUT /credentials` `{apiKey?, webhookSecret?}` (write-only; reemplaza), `PUT /account`
  `{peyAccountRef?, cashBankAccountId, active}`, `DELETE /secrets/{kind}`, `POST /webhook-key` (rota la URL),
  `POST /test-connection`.
- Permiso: mismo `requireManage` (dueño/admin). Auditoría de quién cambió qué y cuándo, **sin valores**.
- Validaciones: sin espacios, longitud máxima, `webhookSecret` con formato `whsec_` válido para
  `StandardWebhookSignature`, key duplicada → conflicto claro.
- `test-connection`: llamada de **solo lectura** con la key de esa clínica (p. ej. `GET /transaction/{id}` con un id
  inexistente: 404 = key válida, 401/403 = inválida). No mueve dinero. Ver decisión D5.
- La cuenta bancaria CoDi se elige de las cuentas de Contabilidad: se lee por un puerto en `clinerya-core` con adaptador
  en `clinerya-app` (igual que `PeyCashLookupAdapter`), sin dependencia directa entre módulos.

### 2.5 Pantalla (Ajustes › Integraciones, junto a WhatsApp)
Tarjeta «Cobros con Pey (CoDi)»: campos API key y secreto del webhook (solo escritura: muestran «Configurada»),
URL del webhook con botón copiar e instrucciones («pégala en el portal de Pey, en esa API key»), selector de cuenta
bancaria CoDi, cuenta de Pey opcional, interruptor activo, botón «Probar conexión» y estados
(conexión verificada / webhook recibido). Mensajes en español, textos de ayuda sobre dónde crear la key en Pey.

## 3. Fases (TDD, un commit por fase, rama nueva desde `CLINYA-2-impl`)

| Fase | Contenido | Prueba que la cierra |
|---|---|---|
| F1 | Migración + repositorio cifrado + fingerprint único + modelo de dominio | Esquema (script) + IT contra PostgreSQL real; la key no aparece en claro en la tabla |
| F2 | `PeyClientProvider` y uso por clínica en emisión y jobs; caché + invalidación | Unitarias: dos clínicas → dos keys; sin credenciales → no `UNKNOWN` |
| F3 | Webhook por URL/clave, bandeja con `clinic_id`, control de clínica del intent | Unitarias + IT: firma de otra clínica rechazada, intent ajeno descartado, clave desconocida 404 |
| F4 | Servicio + API + auditoría + `test-connection` + puerto de cuentas bancarias | Unitarias del servicio, controlador (permisos, secretos no salen), arquitectura |
| F5 | Tarjeta en Ajustes | Pruebas de componente + revisión en el navegador integrado |
| F6 | E2E con **dos clínicas**, fake Pey con key/secreto por clínica, retiro de las env globales, docs | E2E estricto: cada clínica emite con su key y solo acepta su webhook |

## 4. Riesgos

- **Webhook público:** la seguridad descansa en la firma y en una clave de URL no adivinable; hay que limitar tamaño
  (ya existe, 256 KB) y responder sin detalles. La rotación de la URL obliga a reconfigurar el portal de Pey.
- **Cifrado:** depende de la llave maestra de `FieldCipher`; hay que confirmar que está configurada en producción antes de
  guardar credenciales reales (si no, la app debe negarse a guardarlas).
- **Migración de datos:** la clínica que hoy usa las env vuelve a capturar sus credenciales en la pantalla; no se
  importan secretos de entorno a la base automáticamente.
- **Pey solo producción:** ninguna fase hace cobros reales. La primera emisión real ($0.01 MXN) se hará al final, con tu
  confirmación expresa del monto.
- **Reversibilidad:** la migración es aditiva; la reversión documentada borra las credenciales guardadas.

## 5. Decisiones que necesito de ti

- **D1.** ¿Conservo la key/secreto globales de entorno como respaldo solo para desarrollo y E2E, o las retiro por
  completo? (Recomiendo retirarlas en producción y dejar el respaldo solo con un perfil de desarrollo.)
- **D2.** ¿La tarjeta va en Ajustes › Integraciones, junto a WhatsApp? (Recomendado.)
- **D3.** La **política de anticipo** (monto fijo/porcentaje, vigencia del QR) tampoco tiene pantalla. ¿La incluyo como
  F5b o la dejamos para después? Sin ella hay que seguir insertándola por SQL.
- **D4.** ¿Solo dueño/admin puede ver y cambiar las credenciales (igual que WhatsApp)?
- **D5.** ¿Autorizas que la prueba de conexión haga una consulta de solo lectura a Pey con la key de la clínica (sin
  crear cobros)? Si prefieres no llamar a Pey, la conexión se marca verificada con el primer cobro/webhook real.
- **D6.** ¿`cuenta de Pey` (bankAccountId) opcional como propongo, o la clínica debe indicarla siempre?
