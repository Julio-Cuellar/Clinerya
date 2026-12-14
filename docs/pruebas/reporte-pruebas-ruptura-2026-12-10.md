# Reporte de pruebas de ruptura — 10 dic 2026

Rama probada: `integraciones-y-pruebas` (8ee2105). Entorno local: backend en `127.0.0.1:8082` (perfil `local`), frontend en `localhost:5173`, PostgreSQL `medicloud` (se reinicia en cada arranque), cuenta demo sembrada.
Método: API con `curl`/Python (tokens manipulados, fuzzing, carreras de 10 a 40 peticiones simultáneas) y la interfaz en Chrome. No se modificó código.

## Resumen

| Severidad | Cantidad | Tickets |
|---|---|---|
| Grave | 3 | CLINYA-86, CLINYA-87, CLINYA-88 |
| Media | 3 | CLINYA-89, CLINYA-90, CLINYA-91 |
| Baja | 8 puntos en un ticket | CLINYA-92 |

## Hallazgos

### Graves
1. **CLINYA-86 · Caja abre varios turnos a la vez.** 10 aperturas simultáneas crearon 10 turnos `OPEN`. Después `GET cash-sessions/current` y crear un gasto devuelven 500. Falta un índice único parcial `(clinic_id) WHERE status='OPEN'`.
2. **CLINYA-87 · Doble reserva por carrera.** 20 reservas simultáneas del mismo doctor y horario crearon 7 citas. En secuencia sí se rechazan.
3. **CLINYA-88 · Doble clic en «Confirmar» duplica pacientes.** 3 clics enviaron 3 `POST` y se crearon 3 pacientes. El botón no se deshabilita y no hay unicidad sin CURP.

### Medios
4. **CLINYA-89 · Validación ausente en la API.** Se aceptan nacimiento 2100/1800, correo inválido, teléfono `abc`, CURP `123`, nombre vacío, citas en el año 9999, montos de `1e30`, movimientos en 2099, lotes caducados que cuentan como stock y anulación de gasto sin motivo.
5. **CLINYA-90 · Citas atendidas.** `SCHEDULED → COMPLETED` directo es válido y `DELETE` borra físicamente una cita `COMPLETED`.
6. **CLINYA-91 · 500 por errores del cliente.** Enum, UUID, fecha o JSON inválidos, texto demasiado largo, CURP repetido en concurrencia, método no soportado (debía ser 405) y un NUL en el webhook de Pey.

### Bajos (CLINYA-92)
`//` en la ruta devuelve 401; 403 repetido en `plan/assignment`; refresh sin rotación; pantalla «Primera vez» oculta la lista; elementos que se salen del ancho en móvil; `/actuator/health` en `DOWN`; webhook acepta cuerpos firmados de 15 MB; Contabilidad sin verificar a tamaño completo.

## Lo que resistió

| Área | Prueba | Resultado |
|---|---|---|
| Autenticación | JWT `alg=none`, payload alterado, token basura, sin token | 401 |
| Login | Intentos repetidos | 429 al pasar el límite (10/min) |
| Sesión | Refresh y acceso tras logout | 400 y 401, invalidados |
| Aislamiento entre clínicas | Leer y escribir datos de otra clínica con el token Demo, IDOR por `clinicId` | 403 o 400, sin fuga ni escritura |
| Privilegios | Autoasignarse un plan sin ser admin de plataforma | Rechazado |
| Exposición | `/actuator/*`, Swagger, `/v3/api-docs`, `/.env` | 401 |
| CORS | Origen ajeno | 403 |
| Inyección | SQLi en nombre (`DROP TABLE`) | Tabla intacta |
| XSS | `<script>` e `<img onerror>` en nombre | La interfaz los muestra como texto |
| Inventario | 40 salidas de 1 unidad sobre 21 | 21 aceptadas, 19 rechazadas, stock 0 |
| Caja | Montos negativos o 0, doble anulación, doble cierre | 400 |
| Agenda | Solape secuencial, fin antes de inicio, pasado, fuera de horario, referencias de otra clínica | 400 |
| Webhook de Pey | Firma alterada, timestamp ±10 min, replay, sin cabeceras | 401, 401, `ACCEPTED_REPLAY`, 400 |
| Interfaz | Token basura en el navegador | Se renueva con la cookie |

## Confirmación sobre Pey
Un evento con el formato real de Pey (`codi.qr.payment_received`, `transactionId` y `amount` en el nivel superior), con firma válida, queda como `ACCEPTED_UNPARSEABLE`. Las rutas JSON siguen siendo las provisionales; el arreglo corresponde a CLINYA-64 (B3).

## Fuera de alcance / no probado
- Cobro de una cita en Caja y los tickets de pago.
- Adjuntos, recetas, cotizaciones y Contabilidad a fondo.
- Solicitudes de cita y WhatsApp/chatbot.
- Llamadas reales a la API de Pey.

## Errores de la propia prueba (no son defectos)
- La cita «seed» del 11 de diciembre 11:30 que parecía solaparse no existía; ese 201 fue correcto.
- Anular gastos dio 500 porque envié el cuerpo sin `staffId` y `reason`; con el cuerpo correcto responde bien.
- Varias respuestas 401 fueron por rutas con `//` por un id vacío de mi script, no por token vencido.

## Datos de prueba
Quedaron pacientes (`Fuzz`, `Dup`, `DobleClic`), citas del 15 y 22 de diciembre, 10 turnos de caja (9 cerrados a mano en la base para seguir) y un material con movimientos. Todo se borra al reiniciar el backend.
