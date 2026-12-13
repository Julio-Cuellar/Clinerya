# CLINYA-79 A4b — entrega del QR al paciente (W3E)

## 1. Tareas y commits
| Tarea | Commit | Qué |
|---|---|---|
| A4b | `a1f26ad` | `core.payments.PaymentQr` + `PaymentQrPort.findQr(clinicId, intentId)`; `JdbcPaymentQrReader` + `PaymentQrConfig` (Payments); `PaymentEventService.onIssued` entrega el QR; alerta `PAYMENT_QR_NOT_DELIVERED`. |

Diseño: el `issued` solo entrega si gana el CAS de adopción de A4 (misma guarda de intent/attempt; el replay lo corta el inbox). Lee el QR con la clínica del evento y comprueba: existe, mismo `attemptNumber`, no vencido (`QR.expiresAt`, o `event.expiresAt` si Pey no lo dio), cabe en un texto de WhatsApp (4096). Si no, no envía y alerta con solo ids + motivo (`NOT_FOUND`, `ATTEMPT_MISMATCH`, `EXPIRED`, `TOO_LONG`); el evento queda consumido y adoptado (la solicitud no se barre). Mensaje: monto (`MoneyLabel`), vigencia en la zona del reloj de Automation (la que ya usa para horarios), código y una línea de ayuda. Parámetro de plantilla en una sola línea (Meta rechaza saltos de línea).

## 2. Pruebas
- Core: `mvn -o test -pl clinerya-core -Dtest=PaymentQrTest`: ROJO (compilación: `PaymentQr` inexistente) → VERDE 4/4.
- Automation dominio: `PaymentQrDeliveryTest` 18 pruebas (camino feliz, hora local America/Mexico_City, sin expiración, parámetro de una línea, reintento, replay, intento obsoleto, otro intent, solicitud fuera de AWAITING_PAYMENT, solicitud terminal, sin QR, QR de otro intento, vencido, demasiado largo, QR de otra clínica, rollback si falla la cola, suspended y confirmed sin tocar el QR). ROJO por `QrFailure`/constructor inexistentes → VERDE; las pruebas A4/A5 existentes siguen verdes (`PaymentEventConsumersTest` 37, `PaymentConfirmedConsumerTest` 19, `PaymentSweepRaceTest` 50).
- Automation infra: `LoggingPaymentEventAlertsTest` (alerta solo con ids), `AutomationPaymentConfigTest` (cableado). 136 en el módulo.
- Payments: `JdbcPaymentQrReaderIT` 7 pruebas contra PostgreSQL real (`localhost:55432`, base temporal `w3e_qr_it` con todas las migraciones, ya borrada; `PAYMENTS_IT_JDBC_URL=jdbc:postgresql://localhost:55432/w3e_qr_it`): solo ISSUED, aislamiento por clínica, sin texto, sin expiración, solo lectura. `PaymentQrConfigTest` 1.
- Conjunto: `mvn -o test -pl clinerya-core,clinerya-automation/clinerya-automation-domain,clinerya-automation/clinerya-automation-infra,clinerya-payments/clinerya-payments-domain,clinerya-payments/clinerya-payments-infra -am` → BUILD SUCCESS.
- Verificación final: `mvn -o test -pl clinerya-app -am -Dtest='*ArchTest,DomainEventTopologyTest' -Dsurefire.failIfNoSpecifiedTests=false` → 15 pruebas, BUILD SUCCESS.

## 3. No ejecutado
- Envío real por Meta/WhatsApp (prohibido) y renderizado/pago real del QR.
- Cobertura JaCoCo no medida; la cobertura del código nuevo es por pruebas dirigidas a cada rama.
- Contexto Spring completo de `clinerya-app` (no hay `@SpringBootTest` en el app); el cableado solo se probó por pruebas de configuración y ArchTest.

## 4. Contratos para otros
- `com.jclinical.core.payments.PaymentQrPort.findQr(UUID clinicId, UUID intentId): Optional<PaymentQr>`; `PaymentQr(intentId, attemptNumber, qrPayload, expiresAt, amountCents)` con `toString()` redactado. Vacío si el intent no es de esa clínica, no está `ISSUED` o no tiene texto.
- `PaymentEventAlertsPort.qrNotDelivered(clinicId, requestId, intentId, attempt, QrFailure)` (nuevo método; el constructor de `PaymentEventService` recibe `PaymentQrPort` tras `alerts`). Alerta de log `ALERT name=PAYMENT_QR_NOT_DELIVERED ... reason=`: B12/operación puede engancharle un monitor.
- `PaymentQrConfig` publica el bean sin depender de `app.payments.codi.issuance-enabled`; `AutomationConfig` ahora exige un `PaymentQrPort` (lo da Payments en `clinerya-app`).
- El evento `payment.codi.issued` NO cambió.

## 5. Archivos fuera de alcance tocados
Ninguno de B12, B6, emisión ni `HttpPeyClient`. Solo se modificó el doble de pruebas `PaymentWorld` (ya existente) para soportar el puerto y la alerta nuevos.

## 6. Dudas / bloqueos para Julio
1. **No hay imagen del QR (bloqueo).** No existe ZXing ni otra librería QR en `~/.m2` ni en los `pom.xml`, y `WhatsAppSenderPort`/`MetaWhatsAppSender` solo envían texto, interactivos y plantillas (sin subir imagen/media). No inventé dependencias. Se envía el texto del QR tal cual. **El texto de un QR CoDi probablemente no se puede pagar pegándolo en una app bancaria**: para pagar de verdad hace falta una imagen PNG (generarla con ZXing o similar, o usar `qrImage` que Pey devuelve opcional en `POST /codi/qr`, hoy no persistido) más enviar `type=image` por Meta (subir media). ¿Autoriza añadir ZXing y soporte de imagen al sender, o guardar `qrImage`? Hasta entonces la entrega funciona como aviso con código, no como medio de pago garantizado.
2. Fuera de la ventana de 24 h el mensaje usa la plantilla general con todo el texto como único parámetro (límite de Meta 1024 caracteres por parámetro): un QR largo fallaría sin reintento. En la práctica el paciente acaba de chatear (ventana abierta).
3. El texto del QR queda también en `automation.outbound_messages.body` y en el historial del chat (necesario para entregarlo). Confirmar con Seguridad si hay política de retención/redacción para ese campo.
4. Si el QR no se encuentra el `issued` ya quedó consumido y adoptado (no se reintenta solo ni se barre la solicitud): la alerta es la única señal; falta un camino manual de reenvío (A6/B11).
5. Un segundo `issued` del mismo intent con otro `eventId` volvería a enviar el mensaje (hoy B6 lo emite una vez por intent con un solo `markIssued`); el replay del mismo evento sí está deduplicado.
