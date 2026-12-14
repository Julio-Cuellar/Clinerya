# Supuestos Pey de B3 (pendientes del spike)

**Estado:** prototipo local. No se consultó documentación del proveedor ni se hizo tráfico externo. Cada punto debe confirmarse en B3-spike antes de B6/B8.

| Tema | Supuesto codificado | Confirmar con Pey |
|---|---|---|
| Emisión | `POST /charges` | Ruta, versión y operación real para push y QR. |
| Consulta | `GET /charges/by-reference/{reference}` | Si existe consulta por referencia comercial estable y qué estados devuelve. |
| Autenticación | `Authorization: Bearer <llave>` | Nombre/formato de cabecera y si la llave es por clínica/cuenta. |
| Idempotencia | `Idempotency-Key: <intentId UUID>`; la misma llave debe identificar un único cobro | Soporte, ventana de retención, alcance por cuenta y respuesta al replay. Si no está garantizado, un timeout queda `Unknown` y no se reemite. |
| Solicitud | Campos `reference`, `amount`, `currency`, `channel`; `reference=intentId`, `currency=MXN`, canal `PUSH`/`QR` | Nombres y valores exactos aceptados. |
| Monto | `amount` en pesos como decimal de escala 2; conversión exclusiva dentro del adaptador desde centavos `long` | Formato decimal, redondeo y límites. |
| Respuesta | Campos `reference`, `chargeId`, `amount`, `expiresAt`, `qrPayload` | Esquema real, zona/offset de `expiresAt`, unidad y relación de `chargeId` con el webhook existente. El nombre `chargeId` coincide con el que lee `PeyWebhookFields`. |
| Rechazos | HTTP 401 y 422 se tratan como rechazo definitivo, según la máquina de estados del plan; 5xx, timeout, JSON inválido y otros 4xx son ambiguos | Confirmar qué códigos garantizan que no se creó ningún cargo. Hasta entonces, no ampliar la lista de rechazos definitivos. |
| Ausencia en consulta | HTTP 404 es no concluyente por defecto | Si y cuándo una consulta de ausencia es concluyente; en especial, relación con la ventana de idempotencia (Q-P1). |
| Reintentos | No hay reintentos automáticos en el adaptador | Política permitida para consultas; toda nueva emisión requiere decisión del flujo superior y reconciliación/idempotencia. |
| Timeouts | Configurables en milisegundos: `app.payments.pey.connect-timeout-ms`, `read-timeout-ms`, `total-timeout-ms` | Valores recomendados, máximos y si el timeout total es compatible con la latencia de Pey. |
| URL base | HTTPS requerido en configuración; HTTP se acepta únicamente para loopback de pruebas | Host oficial de sandbox/producción y certificados requeridos. |

La API observada en el webhook actual solo expone `eventType`, `transactionId`, `chargeId` y `paidAmountCents` por medio de `PeyWebhookFields`/`PeyWebhookPayloadReader`. No se infieren de ello campos firmados `paidAt`, moneda o cuenta; esa validación sigue bloqueada hasta el spike.
