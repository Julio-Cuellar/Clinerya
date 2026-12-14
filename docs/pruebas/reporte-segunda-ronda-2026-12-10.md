# Segunda ronda de pruebas de ruptura · 10 dic 2026

**Build probado:** `integraciones-y-pruebas` @ `1eaf08b` (incluye #21–#25 y #27) **más** la rama `CLINYA-87-agenda-sin-doble-reserva`, que es donde quedó fusionado el PR #26 (CLINYA-90). Backend local (perfil `local`, base `medicloud_fixes` reseteada), frontend vite 5173, RabbitMQ de pruebas aparte. Las pruebas se hicieron por API (HTTP directo, con concurrencia) y en Chrome (flujos de interfaz).

## Hallazgo de proceso (el más importante)

**CLINYA-90 no está en `integraciones-y-pruebas`.** El PR #26 se fusionó con base `CLINYA-87-agenda-sin-doble-reserva` (la rama ya estaba fusionada), así que sus 4 commits viven solo en esa rama. Con `integraciones-y-pruebas` tal cual: se puede pasar una cita de Programada a Completada y se puede borrar una cita ya atendida. Con la rama 87 fusionada, la matriz de estados funciona. **Acción:** abrir un PR nuevo desde `CLINYA-87-agenda-sin-doble-reserva` hacia `integraciones-y-pruebas`.

## Lo que se corrigió y se comprobó (con la rama 87 incluida)

| Ticket | Prueba | Resultado |
|---|---|---|
| 86 | 10 aperturas simultáneas de turno; abrir segundo turno | 1 turno abierto, mensaje claro |
| 87 | 10 reservas simultáneas del mismo hueco | 1×201, 9×400 |
| 88 | triple clic en Confirmar del alta de paciente (Chrome) | 1 paciente |
| 89 | validaciones de paciente, gasto, material, movimiento | rechazan montos negativos, 0, topes y fechas |
| 90 | matriz de estados, borrar cita atendida, reagendar atendida | rechazados (solo con la rama 87) |
| 91 | webhook 2 MB → 413; firma mala 401; replay idempotente; ruta inexistente | correcto |

## Hallazgos nuevos

| # | Severidad | Hallazgo | Evidencia |
|---|---|---|---|
| F1 | Alta | **Anular un egreso de caja varias veces a la vez crea una contra-póliza por cada intento.** Un egreso de 10.00 anulado con 6 peticiones simultáneas generó 6 contra-pólizas de 10.00. Otro de 3.00: 5 contra-pólizas. El diario quedó con 17 reversos para 4 egresos anulados. | `POST /cash-expenses/{id}/void` ×6 en paralelo, luego `GET /accounting/journal-entries/query` |
| F2 | Alta (por confirmar) | **Anular un ticket (cobro) no genera contra-póliza.** Hay asientos `PagoRegistrado` pero ninguno de anulación; los tickets quedan VOIDED y la contabilidad conserva el ingreso. Puede ser funcionalidad pendiente, no regresión. | 2 tickets anulados, 0 asientos de anulación |
| F3 | Media | **Anular el mismo ticket 6 veces a la vez devuelve 200 las 6 veces** (secuencial da 400). No hay bloqueo en la transición, igual que F1. | `POST /tickets/{id}/void` ×6 |
| F4 | Media | **Transiciones de cita sin bloqueo:** 8 cancelaciones simultáneas dan 6×200 y 2×400; una carrera CONFIRMED/CANCELLED/COMPLETED sobre la misma cita termina CANCELLED aunque la petición COMPLETED respondió 200 (se pierde la atención). | `PATCH /appointments/{id}/status` en paralelo |
| F5 | Media | **Subir un archivo demasiado grande, o con nombre de 1000 caracteres, responde 500** («Ocurrió un error interno»). Falta manejar `MaxUploadSizeExceededException` (debería ser 413 con mensaje). | 5 errores en el log, mismo tipo |
| F6 | Media | **Notas clínicas sin validación de signos vitales:** temperatura 99 y -50, frecuencia cardiaca 5000, saturación 150, peso negativo, un `doctorId` inexistente y un subjetivo de 1 MB se guardan con 201. | `POST /patients/{id}/clinical-notes` |
| F7 | Media | **El registro de usuario acepta correos inválidos** (`noesemail` devolvió 201). Guarda también HTML en el nombre (`<script>…`), que hoy React escapa pero llegaría tal cual a correos o PDF. | `POST /users/register` |
| F8 | Media | **Cruzar de clínica responde 401 «Tu sesión expiró» en varios módulos** (agenda, caja, inventario, salas, personal, tickets) en lugar de 403 como hace pacientes. No hay fuga de datos, pero el frontend interpreta un 401 como sesión caducada. | token de showcase contra el `clinicId` de demo |
| F9 | Media | **Borrar un paciente con citas, notas y cobros devuelve 204 y deja las citas apuntando a un paciente que ya no existe** (siguen saliendo en `by-patient`). | `DELETE /patients/{id}` |
| F10 | Media | **Un material con control por lotes acepta entradas sin número de lote ni caducidad** (201). | `POST /materials/{id}/movements` |
| F11 | Baja | Mensajes con texto corrupto («pasÃ³», «presentaciÃ³n»): `AppointmentService.java:485` y la validación de material tienen la codificación mal. | respuestas 400 de agenda e inventario |
| F12 | Baja | **Un gasto de 1,000,000,000 se acepta con la caja en 0:** el turno cierra con esperado -1,000,000,050 y diferencia de +1,000,000,590. Un cobro de 1e12 también pasa sin tope; el gasto sí tiene tope (999,999,999,999.99). | `POST /cash-expenses`, `/tickets` |
| F13 | Baja | **Apertura de caja con 0.001 se acepta** (3 decimales) y queda como 0.0. El mensaje de «gasto 0.001» dice que excede 999999999999.99 cuando el problema son los decimales. | `POST /cash-sessions` |
| F14 | Baja | Código interno de material duplicado se acepta. | `POST /materials` con el mismo `internalCode` |
| F15 | Baja | **En la agenda, el cuadro «Confirmar materiales usados» no se cierra tras completar la cita.** Un segundo clic da el error «estado terminal (COMPLETED)». Ya existía antes de CLINYA-90: `completing` solo se apaga con el botón Atrás. | `AgendaScreen.tsx`, `onChanged` solo actualiza la cita |
| F16 | Baja | Con CURP en minúsculas el alta responde 409 genérico en lugar del 400 de duplicado con mensaje. | `POST /patients` |
| F17 | Baja | El límite de intentos de login es por IP y se salta con `X-Forwarded-For` si el backend se expone sin proxy (con 1 proxy de confianza toma el último salto). No hay bloqueo por cuenta. En producción con nginx no aplica. | 14 logins con XFF distinto, todos pasaron |
| F18 | Info | El webhook de Pey acepta y guarda como `ACCEPTED_UNPARSEABLE` un payload real de Pey (`transactionId` en la raíz): las rutas JSON siguen provisionales hasta B3. Ya conocido. | `wh.py` |
| F19 | Info | `/actuator/health` devuelve `DOWN` (grupos liveness y readiness). No se investigó la causa; en esta ejecución no hay Stripe ni Google reales. | `GET /actuator/health` |

## Lo que resistió

Autenticación (credenciales malas, JWT manipulado, `alg=none`, esquema Basic, token basura), límite de login 10/min (429, también para cuerpos mal formados), pacientes (IDOR 403, duplicados bajo 12 altas simultáneas, SQLi/XSS/emoji, 8 validaciones), agenda (empalmes, horarios, pasado, domingo, citas de varios días, referencias inexistentes, 10 reservas simultáneas), caja (cierres simultáneos 1×200, doble apertura), inventario (12 ajustes de salida concurrentes sobre stock 50: exactamente 5 pasan y el stock queda en 0), adjuntos (rechaza .exe/.html/.svg y PDF falso por contenido, sanitiza `../../` al descargar, `nosniff`), webhook de Pey (firma, replay, tiempo, 413), rutas raras (`%00`, `..%2f`, `.git`, actuator con 401), interfaz (11 pantallas sin errores de consola, token basura renovado por la cookie, búsqueda de pacientes con `.*`, `(((`, SQLi, 3000 caracteres).

## No probado en esta ronda

Cotizaciones y visitas con materiales, recetas, compartir expediente por enlace, planes y límites de plan, personal e invitaciones, WhatsApp con firma real, Stripe (deshabilitado), integración Google Calendar, contabilidad (saldos iniciales, reportes), y pruebas visuales con captura (las capturas de Chrome se colgaron; se usó DOM y red).
