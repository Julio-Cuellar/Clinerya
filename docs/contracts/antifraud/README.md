# Contratos Antifraude v1.0 (`CLINYA-10` / `CLINYA-51`)

Contratos compartidos entre `clinerya-payments` (Java) y `clinerya-antifraud` (Python).

## Convenciones congeladas (v1.0)
- **Estilo:** `camelCase`, `additionalProperties: false` (`extra="forbid"` en Pydantic y fallo ante campos desconocidos en Jackson).
- **Montos:** enteros en centavos (`amountCents`, `expectedAmountCents`, `paidAmountCents`, `clinicAvgDepositCents`) con `currency: "MXN"`. Incluye fixture de `1` centavo (D1).
- **Privacidad:** cero PII y cero secretos. `patientHmac = HMAC-SHA256(secreto, clinicId + ":" + patientId)` (64 caracteres hex en minúsculas; el secreto vive solo en Payments).
- **Identificadores deterministas (UUIDv5):**
  - Namespace fijo: `7c9e6679-7425-40de-944b-e07fc1f90ae7`
  - `PRE_QR` response: `assessmentId = uuid5(NAMESPACE, requestId)`
  - `POST_WEBHOOK` completed: `eventId = uuid5(NAMESPACE, correlationEventId)`
- **Política:** `policyVersion: "v1.0.0"`, `schemaVersion: "1.0"`. Umbrales: `< 40` `ALLOW`, `40–69` `REVIEW`, `>= 70` `BLOCK` (tope 100; `ALLOW` sin razones = `0`). `LATE_PAYMENT_AFTER_EXPIRY` y `HOLD_EXPIRED_AT_PAYMENT` son excluyentes (gana `LATE`).
