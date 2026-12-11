# Contratos Antifraude v1.0 (`CLINYA-10` / `CLINYA-51`)

Contratos compartidos entre `clinerya-payments` (Java) y `clinerya-antifraud` (Python).

## Convenciones propuestas (v1.0)
- **Estilo:** `camelCase`, `additionalProperties: false` (`extra="forbid"` en Pydantic y fallo ante campos desconocidos en Jackson).
- **Montos:** enteros en centavos (`amountCents`, `expectedAmountCents`, `paidAmountCents`, `clinicAvgDepositCents`) con `currency: "MXN"`. Incluye fixture de `1` centavo (D1).
- **Privacidad:** cero PII y cero secretos reales. `patientHmac = HMAC-SHA256(secreto, clinicId + ":" + patientId)` en hexadecimal minúsculas (64 caracteres); en producción el secreto vive únicamente en Payments y nunca se monta en el servicio Python.
- **Identificadores deterministas (UUIDv5):**
  - Namespace fijo: `7c9e6679-7425-40de-944b-e07fc1f90ae7`
  - `PRE_QR` response: `assessmentId = uuid5(NAMESPACE, requestId)`
  - `POST_WEBHOOK` completed: `eventId = uuid5(NAMESPACE, correlationEventId)`
- **Política:** `policyVersion: "v1.0.0"`, `schemaVersion: "1.0"`. Umbrales: `< 40` `ALLOW`, `40–69` `REVIEW`, `>= 70` `BLOCK` (tope 100; `ALLOW` sin razones = `0`). `LATE_PAYMENT_AFTER_EXPIRY` y `HOLD_EXPIRED_AT_PAYMENT` son excluyentes (gana `LATE`).

## Vector de prueba para `patientHmac` (solo fixtures, nunca producción)
Para verificar que Java y Python calculan exactamente el mismo pseudónimo:
- **Algoritmo:** `HMAC-SHA256`, UTF-8, salida hexadecimal en minúsculas.
- **Secreto de prueba:** `clinerya-antifraud-test-hmac-secret-v1`
- **`clinicId` sintético:** `2c8e1a40-1111-4444-8888-1234567890ab`
- **`patientId` sintético:** `c4d5e6f7-4444-4444-8888-1234567890aa`
- **Mensaje (`clinicId:patientId`):** `2c8e1a40-1111-4444-8888-1234567890ab:c4d5e6f7-4444-4444-8888-1234567890aa`
- **`patientHmac` esperado:** `d47fa2a6db32613347f906babf5a64373fce80dfb5e5741ab304c53822e46cd3`

## Validación cruzada ida y vuelta Java ↔ Python (diferida a `IT-01`)
Conforme a la autorización 1.3 de la fase `K0` (`CLINYA-10` / `CLINYA-51`), esta entrega contiene exclusivamente documentos de contrato, JSON Schemas y fixtures, sin código de servicio ni dependencias nuevas.

La prueba automatizada de serialización/deserialización ida y vuelta (rechazando campos extra o faltantes) queda diferida a **`IT-01`** con los siguientes responsables:
- **Python (`pytest` + Pydantic `extra="forbid"`):** Osmar Hernández (fases `K1`/`K3` — `CLINYA-53`, `CLINYA-61`).
- **Java (Jackson `FAIL_ON_UNKNOWN_PROPERTIES`):** Ing. Julio Ignacio Gonzaga / Julio Cuellar (fase `B5` — `CLINYA-65`).

## Firma del contrato v1.0
El contrato v1.0 queda congelado una vez revisado y firmado en Jira (`CLINYA-51`) por:
- Ing. Julio Ignacio Gonzaga
- Julio Cuellar
- Osmar Hernández
