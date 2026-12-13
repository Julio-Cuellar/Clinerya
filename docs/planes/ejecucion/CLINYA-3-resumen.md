# CLINYA-3 · Agentes Gemini/DeepSeek y canal Telegram — resumen de ejecución

Rama de integración: `CLINYA-3-agentes-telegram` (parte de `CLINYA-2-pc`; abrir su PR **después** del de CLINYA-2).

## Qué quedó
- **Selector "Seleccionar agente"** (Gemini / DeepSeek) y **lista única de modelos por agente**, desde un catálogo configurable
  (`app.automation.agents` en `application.yml`). Un modelo guardado que ya no está en la lista sigue funcionando y se marca "(anterior)".
- **Credenciales por agente y por clínica**, cifradas (`clinic_agent_credentials`, `active_agent`). Cambiar de agente conserva la clave del otro.
- **DeepSeek**: adaptador Chat Completions (herramientas, sin modo thinking, reintento único en 429/5xx, errores sin cuerpo ni clave),
  aviso de transferencia de datos obligatorio. **Enrutador** por clínica según el agente activo.
- **Canal Telegram** por clínica: bot propio, webhook con secreto en tiempo constante, vínculo chat↔teléfono solo con contacto propio
  (`contact.user_id == from.id`) y solo en chats privados, QR por `sendPhoto`, sin ventana de 24 h ni plantillas.
- **"Agregar canal"** (WhatsApp o Telegram) en el asistente; el asistente solo se activa con agente verificado y al menos un canal verificado.

## Frentes y commits
F0 contratos `c45d351` · A ajustes `0582184` · B proveedores `ebc1b8d` · C Telegram `198b35d` · D frontend `01fb3e4` ·
integración y correcciones (supervisor) sobre la rama de integración.

## Defectos encontrados al integrar (todos con prueba en rojo primero y corregidos)
1. Dos `FieldCipher` en el contexto: los repositorios nuevos necesitan `automationFieldCipher`.
2. Faltaba un bean `Clock` para Telegram.
3. `gemini_model` seguía `NOT NULL` y rompía el guardado (409): migración `V20261215_1200` + `JdbcChannelSettingsIT`.
4. Fechas nulas de verificación/aviso lanzaban `NullPointerException` (500): `JdbcAgentCredentialsIT`.
5. Telegram usaba un id de proveedor fijo y chocaba con `uq_outbound_messages_wa_id`: cada respuesta se reenviaba en cada ciclo (20 duplicados):
   `TelegramOutboundSenderTest`.
6. Un grupo de Telegram podía vincularse a un teléfono: ahora solo chats privados (`TelegramWebhookControllerTest`).
7. Borrar la configuración de Telegram fallaba si Telegram ya no reconocía el token.

## Verificación
- Backend: `mvn -o test -pl clinerya-app -am` con ITs reales en BD temporal: sin fallos salvo `AppointmentServiceTest.rescheduleAppointment_readsTheAppointmentWithARowLock`,
  que depende de la hora del día y falla cerca de medianoche (ajeno a este cambio).
- Frontend: `tsc -b` limpio y 103 archivos / 501 pruebas.
- Stack real (Flyway 0900/1000/1100/1200 aplicadas): `tools/e2e/agents_telegram_e2e.py` **75 PASS / 0 FAIL**;
  regresión `pey_payment_flow_e2e.py --strict` **182 PASS / 0 FAIL / 0 HUECOS**.
- Recorrido en navegador: selector, lista de modelos propia por agente, aviso de DeepSeek, "Agregar canal" → Telegram y guardado del token.

## No verificado / pendiente
- **Nada se probó contra Gemini, DeepSeek, Telegram ni Meta reales** (todo con `tools/e2e/stack-pc/fake_ai.py`). Falta una prueba humana con una clave real de cada proveedor;
  en especial el *function calling* de los modelos `gemini-4-*`, que no se pudo confirmar.
- Telegram exige un webhook HTTPS público: en producción hay que definir `APP_PUBLIC_BASE_URL`.
- Revisión legal de la transferencia de datos de pacientes a DeepSeek (el aviso ya es obligatorio).
- Las columnas `gemini_*` de `clinic_channel_settings` quedan sin uso: retirarlas en una migración posterior (siguen conteniendo la clave cifrada antigua).
- `telegram_callback_options` no tiene limpieza periódica.
- No se hizo push ni PR.
