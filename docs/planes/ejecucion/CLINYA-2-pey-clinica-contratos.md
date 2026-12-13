# CLINYA-2 · Pey por clínica — contratos comunes (F0)

Fuente de diseño: `docs/planes/plan-clinya-2-pey-por-clinica.md` (rama `CLINYA-2-plan-pagos`). Este archivo fija lo que
los tres frentes comparten para trabajar en paralelo sin chocar. **No se cambia sin avisar al supervisor.**

## 1. Lo que ya existe tras F0 (commit de contratos)
- `ClinicPeyAccount(clinicId, peyAccountRef /*opcional*/, cashBankAccountId, active)`: sin `apiKeyRef`.
  Nota: la columna `pey_account_ref` sigue `NOT NULL` y `api_key_ref` sigue existiendo en la base hasta que F1 migre.
- `PeyCredentials` (record, `toString` sin secretos) y `ClinicPeyCredentialsPort` (`findByClinic`, `findByWebhookKey`,
  `save(credentials, updatedBy)`, `markConnectionVerified`, `markWebhookVerified`), `DuplicatePeyApiKeyException`.
- `PeyClientProvider` (`forClinic(clinicId)` lanza `PeyAccountNotConfiguredException` sin API key; `invalidate(clinicId)`).
  Los puertos aún **no tienen implementación**: F1 (frente A) implementa el puerto de credenciales y F2 (frente A)
  el proveedor.

## 2. Reparto y propiedad de archivos
| Frente | Fases | Dueño de |
|---|---|---|
| A (rama `CLINYA-2-pc-a-core`) | F1, F2, F3 | migraciones `V20261214_0900` y `V20261214_1000`; `domain/account/**` (salvo lo de F0), `domain/issuance/**`, `domain/jobs/**`, `domain/webhook/**`, `domain/pey/**`; infra `persistence/Jdbc*`, `pey/**`, `config/Codi*`, `config/Pey*`, `jobs/PaymentJobsConfig`, `adapters/in/web/PeyWebhookController`; scripts `tools/migrations/payments_*` |
| B (rama `CLINYA-2-pc-b-settings`) | F4 | paquete nuevo `domain/settings/**`, infra `adapters/in/web/PeySettings*`, `settings/**` (verificador, auditoría), migración `V20261214_1100`; `clinerya-core` (puerto de cuentas bancarias CoDi); `clinerya-app/.../payments/**` (adaptadores de permisos y bancos); pruebas de arquitectura |
| C (rama `CLINYA-2-pc-c-ui-e2e`) | F5, F6 (preparación) | `clinerya-frontend/**`; `tools/e2e/**`; `/home/julio_jcode/Documentos/Clinerya-wt/_briefs/stack/**` (compose, `fake_pey.py`, `send_webhook.py`); documentación del E2E |

Un frente **no edita** archivos de otro. Si necesitas un cambio fuera de tu propiedad, descríbelo en tu informe
(sección «Pedidos a otros frentes»); el supervisor lo resuelve al integrar.

## 3. Contrato de URL del webhook (F3 la implementa, F4 la muestra, F6 la usa)
`POST /api/v1/public/payments/pey/webhook/{webhookKey}`; `webhookKey` = 43 caracteres URL-safe (32 bytes aleatorios en
base64url sin relleno). La ruta vieja sin clave sigue existiendo solo si hay secreto de entorno
(`app.payments.pey.webhook.secret`), marcada obsoleta; el supervisor decide su retiro en F6.
Códigos: clave desconocida → **404** cuerpo genérico; firma inválida/vencida → 401; faltan cabeceras → 400;
secreto de la clínica sin configurar → 503.

## 4. Contrato de la API de configuración (F4 la implementa, F5 la consume)
Base: `/api/v1/clinics/{clinicId}/payments/pey/settings`. Permiso: `MANAGE_INTEGRATIONS` (mismo que WhatsApp); sin
permiso → 403 con el formato de error que ya usa el proyecto. Los secretos **solo entran**.

`PeySettingsView` (respuesta de todos los endpoints salvo los dos últimos):
```json
{ "hasApiKey": true, "apiKeyHint": "****ab12", "hasWebhookSecret": true,
  "webhookPath": "/api/v1/public/payments/pey/webhook/<webhookKey>",
  "peyAccountRef": null, "cashBankAccountId": "uuid|null", "active": false, "canActivate": false,
  "connectionVerifiedAt": "ISO-8601|null", "webhookVerifiedAt": "ISO-8601|null" }
```
`canActivate` = hay API key, secreto del webhook y cuenta bancaria CoDi elegida. `webhookPath` es relativo; el
frontend antepone el origen público configurado (como hace la tarjeta de WhatsApp).

| Método y ruta | Cuerpo | Resultado |
|---|---|---|
| `GET /` | — | `PeySettingsView` (si la clínica nunca configuró nada, todo falso/nulo y ya con `webhookPath` generado la primera vez que se guarda algo, no antes: antes `webhookPath: null`) |
| `PUT /credentials` | `{ "apiKey"?: string, "webhookSecret"?: string }` (al menos uno; el que no viene no se toca) | vista; 409 si la API key ya es de otra clínica; 400 con mensaje en español si el secreto no es un `whsec_` válido |
| `PUT /account` | `{ "peyAccountRef"?: string, "cashBankAccountId": uuid, "active": boolean }` | vista; `active=true` exige `canActivate` (si no, 400) |
| `DELETE /secrets/{kind}` | `kind` ∈ `API_KEY`, `WEBHOOK_SECRET` | vista; borrar la API key desactiva la cuenta |
| `POST /webhook-key` | — | vista con `webhookPath` nuevo (la anterior deja de valer) |
| `POST /test-connection` | — | `{ "status": "OK"\|"INVALID_KEY"\|"UNREACHABLE"\|"NOT_CONFIGURED", "message": string }` |
| `GET /bank-accounts` | — | `[ { "id": uuid, "name": string } ]` cuentas bancarias de Contabilidad elegibles |

## 5. Migraciones asignadas (no usar otras versiones)
- `V20261214_0900__payments_pey_credentials.sql` (A, F1): tabla `payments.clinic_pey_credentials`
  (`clinic_id` PK, `api_key_enc`, `webhook_secret_enc`, `webhook_key` único, `api_key_fingerprint` único parcial,
  `connection_verified_at`, `webhook_verified_at`, `updated_by`, `updated_at`, `created_at`, `version`);
  `clinic_pey_accounts.pey_account_ref` pasa a nullable; se elimina `api_key_ref` (y su CHECK). Actualiza
  `tools/migrations/payments_m1_schema_test.sh` y agrega un script de esquema nuevo.
- `V20261214_1000__payments_webhook_inbox_clinic.sql` (A, F3): `pey_webhook_inbox.clinic_id UUID NULL` + índice.
- `V20261214_1100__payments_pey_settings_audit.sql` (B, F4): bitácora `payments.pey_settings_audit`
  (`id`, `clinic_id`, `user_id`, `action`, `at`; sin valores de secretos).

## 6. Reglas heredadas (plan v4.19 §1.1)
Pruebas primero; sin PII ni secretos en logs, eventos ni errores; sin FK entre módulos; centavos `long`; migraciones
nuevas con comentario (objetivo/objetos/reversión); `PeyApiKey` solo en `com.jclinical.payments..` (la
`PaymentsIsolationArchTest` lo vigila).
