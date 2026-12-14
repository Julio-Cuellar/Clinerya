# B3-spike: lectura de la documentación oficial de Pey (2026-12-12)

Fuentes leídas: `https://docs.pey.mx/openapi.json` (CoDi API, versión 2026-10-20), `/docs/tutorials/getting-started/set-up-webhooks/`, `/create-an-api-key/`, `/docs/webhooks/codi/qr/` y `/docs/webhooks/codi/pn/`. No se hizo ninguna llamada a la API ni ningún cobro.

## Hechos confirmados

| Tema | Lo que dice Pey |
|---|---|
| URL base | `https://api.pey.mx`, **solo producción**. El sandbox figura como «pronto». Pey recomienda probar en producción con montos de $0.01 MXN. |
| Autenticación | `Authorization: Bearer <API key>`. |
| Emitir QR | `POST /codi/qr`: `amount` (MXN, número; 0 = lo captura el pagador), `bankAccountId`, `concept` (≤ 40), `expiration` (s; 0 = no expira; mínimo 360), `numRef` (1 a 7 dígitos), `metadata` (≤ 50 pares, valores ≤ 500). Responde 201 con `id` (IDC de Banxico), `qrString`, `qrImage` opcional. |
| Emitir push | `POST /codi/pn`: `amount` (0 < monto ≤ 1,000,000), `phoneNumber` (10 dígitos), `expiration` (por defecto 360, mínimo 360), `numRef`, `concept`, `bankAccountId`, `metadata`. Responde 200 con `codiId` y `transactionId`. |
| Consulta | `GET /transaction/{id}` (estado `PENDING` o `PAID`, `datePaid` en segundos, `amount` en pesos). `GET /transaction/codi/qr/{id}` lista las transacciones de un QR. **No hay consulta por referencia comercial.** |
| Idempotencia | **No documentada**: no hay cabecera ni campo de idempotencia en la especificación. |
| Un QR | Se puede pagar más de una vez hasta que expire; cada pago genera su propio evento y su `transactionId`. |
| Webhook | Se configura en el portal por API key (una sola URL por key). Firma con **Standard Webhooks** (`webhook-id`, `webhook-timestamp`, `webhook-signature`, secreto `whsec_...`). |
| Payload QR | Plano: `type=codi.qr.payment_received`, `transactionId`, `codiQrId`, `amount` (pesos), `datePaid` (segundos), `numRef`, `concept`, `bankAccountId`, `apiKeyId`, `metadata`. |
| Payload push | Igual, con `type=codi.pn.payment_received` y **sin** `codiQrId`. |
| Cuenta de pruebas | Pey publica una CLABE de pruebas cuyos pagos **no se devuelven**. No se usó. |

## Contradicciones con los supuestos del plan (B3/B7)

1. **B7 (webhook):** el lector buscaba `/data/transactionId`, `/data/chargeId` y `/data/amountCents`. Con un webhook real quedaba `transactionId=null` y se guardaba como no interpretable. **Corregido en este commit** (cuerpo plano, monto en pesos convertido a centavos de forma exacta, `datePaid` en segundos, MXN implícito en eventos `codi.*`, tipos liquidados `codi.qr.payment_received` y `codi.pn.payment_received`).
2. **Correlación del push:** el push no trae `codiQrId`; la emisión devuelve `transactionId`. El lector usa `transactionId` como `chargeId` en eventos `codi.pn.*`. En QR el `chargeId` es `codiQrId` (el `id` de la emisión).
3. **B3 (`PeyClient`/`PeyApiAssumptions`):** rutas `/charges` y `/charges/by-reference/`, cabecera `Idempotency-Key` y campos `reference`, `amount` (centavos), `chargeId`, `expiresAt`, `qrPayload` **no existen** en Pey. **Pendiente: no se tocó** porque cambia el contrato del puerto y la semántica de `UNKNOWN` (ver decisiones).

## Decisiones pendientes (afectan al plan v4.19)

- **D-A. `UNKNOWN` sin idempotencia ni consulta por referencia.** Si `POST /codi/qr` agota el tiempo, Pey puede haber creado el QR y no hay forma de preguntar por él. Opciones: (a) enviar `intentId` en `metadata` y resolver el `UNKNOWN` cuando llegue el webhook (el `metadata` se devuelve en él), o a mano por un caso de revisión; (b) no reintentar nunca y expirar el intent.
- **D-B. Referencia numérica.** `numRef` admite solo 7 dígitos; no cabe un UUID. La correlación debe ir por `metadata` y por `codiQrId`/`transactionId`.
- **D-C. Pagos duplicados de un QR.** Un QR vigente se puede pagar varias veces; el ledger ya clasifica `DUPLICATE`, pero conviene fijar `expiration` mínimo útil y tratar el segundo pago como caso de revisión/reembolso.
- **D-D. Solo producción.** Cualquier prueba end-to-end con `POST /codi/*` mueve dinero real. Requiere confirmación expresa del monto antes de cada emisión.
- **D-E. Estados.** Pey solo distingue `PENDING` y `PAID`; la expiración y el fallo los decide Payments con su propio reloj.
- **D-F. Secreto por API key.** Hay un solo webhook y un solo secreto por API key; el modelo «secreto por cuenta de clínica» del plan (Q-P2) queda como un secreto por key de Pey.
