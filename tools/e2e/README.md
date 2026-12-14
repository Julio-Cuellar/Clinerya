# Prueba de punta a punta del flujo de pago (CLINYA-2)

## Política de anticipo por clínica (CLINYA-3 frente G)

`deposit_policy_e2e.py` valida GET por defecto y límites, PUT inválido, rechazo de activación sin cuenta CoDi activa,
guardado y lectura de una política válida, y aislamiento de otra clínica. Usa la sesión local de demo; no llama a Pey.
El script se edita y compila como parte del frente, pero no se ejecuta contra el stack durante esta entrega.

```bash
python3 tools/e2e/deposit_policy_e2e.py
```

`pey_payment_flow_e2e.py` recorre el flujo completo de un anticipo CoDi con la aplicación real, PostgreSQL real,
RabbitMQ real y el servicio antifraude real (API + worker). **El único doble es Pey** (`fake_pey.py`): Pey solo tiene
producción y esta prueba jamás lo toca ni usa credenciales reales.

Python 3 estándar (sin dependencias); habla con la aplicación por HTTP y con PostgreSQL/RabbitMQ por `docker exec`.

## Qué prueba

| Escenario | Qué recorre | Aserciones clave |
|---|---|---|
| **A** camino feliz | El médico acepta la solicitud por REST (`POST /appointment-requests/{id}/accept`) → Automation publica `appointment.request.resolved(PAYMENT_REQUIRED)` por su outbox → Payments acepta el intent y publica `payment.codi.queued` → Automation puede encolar «Estamos generando tu QR de anticipo…» → PRE_QR real → renueva el hold → `POST /codi/qr` al Pey simulado → `ISSUED` → `payment.codi.issued` → Automation (`AWAITING_PAYMENT`, `active_intent_id`, mensaje de WhatsApp encolado con monto y código) → webhook firmado `codi.qr.payment_received` → bandeja → `RISK_PENDING` → `fraud.assessment.requested` → worker real → `completed` → `PAID` → `payment.codi.confirmed` → A5 → cita `BOOKED` | monto en pesos exactos (`150.5`), `metadata.intentId`, una sola llamada a Pey, `qr_payload`/`pey_charge_id`/`expires_at`, hold renovado, ledger `PRIMARY`, cita en Agenda y hold `CONSUMED` |
| **A(a)** replay | mismo `webhook-id`; mismo `transactionId` con otro `webhook-id` | `REPLAY`/`DUPLICATE` sin efectos nuevos (bandeja, ledger, antifraude, citas, mensajes) |
| **A(b)** segundo pago | otro `transactionId` sobre el mismo QR ya pagado | ledger `DUPLICATE`, caso de revisión, intent sigue `PAID`, sin segunda cita |
| **B** monto distinto | webhook con $140.00 en lugar de $150.50 | `REVIEW_REQUIRED`, dinero en el ledger, caso `AMOUNT_MISMATCH`, sin cita, hold vivo, aviso de «verificando pago» al paciente |
| **C** `UNKNOWN` | para el Pey simulado (`docker stop`), el médico acepta | intent `UNKNOWN`, sin `pey_charge_id`, hold intacto; tras reiniciar Pey y un ciclo de jobs **sigue sin reemisión**; un webhook con `metadata.externalMetadata.intentId` lo vincula, llega a `PAID` y la cita queda `BOOKED` |
| **D** QR vencido | baja `expires_at` del intent por SQL | B12 (jobs reales): `ISSUED→EXPIRED→CLOSED`, `payment.codi.failed`, Automation: `PAYMENT_FAILED`, hold liberado, aviso al paciente, sin ledger |
| **E** firma inválida | firma ajena, mal formada, marca de tiempo vieja, sin cabeceras, cuerpo alterado | 401/400 y nada en la bandeja |
| **F** conexión | Ejecuta `POST /test-connection` con la configuración de A | El doble devuelve 404 para la transacción inexistente y Ajustes confirma la conexión |
| **G** dos emisores | La demo y una segunda clínica registrada por la API pública emiten QR | Un POST por intent y la huella de la clave de su clínica en el log del doble |
| **H** aislamiento | Firma de A en la URL de B. Luego, firma y URL de A con un intent de B | 401 y sin bandeja en el primer envío. `CLINIC_MISMATCH` y sin liquidación, ledger ni cita en el segundo |
| **I** URL desconocida | Envía un webhook firmado a una ruta con clave aleatoria | 404 y sin bandeja |
| **J** sin credenciales | Acepta una solicitud de B antes de configurar Pey | `ISSUE_FAILED` con `PEY_ACCOUNT_NOT_CONFIGURED`, sin cargo ni POST en Pey y con aviso de fallo a Automation |
| **K** secretos | Consulta Ajustes, PostgreSQL y los logs del backend para ambas clínicas | Vista pública sin secretos, `ENC_GCM_V2:` en las dos columnas y ausencia de valores en los logs |
| transversales | | ninguna DLQ de RabbitMQ crece, colas drenadas, sin `ERROR` de payments/automation, sin QR ni teléfonos en logs |

Las comprobaciones históricas H1–H4 están descritas en `docs/planes/ejecucion/CLINYA-2-e2e-pago.md`.
Con `--strict`, una regresión en cualquiera de ellas cuenta como `FAIL`. Sin esa opción se muestra como `HUECO`.

## Levantar stack-pc

El supervisor ejecuta esta sección una vez integrados F1–F6. Usa el proyecto `clinerya-impl` y los puertos de la
configuración anterior, incluido el backend en `localhost:18082` y PostgreSQL en `localhost:55432`. Detén el stack
anterior con su Compose y conserva sus volúmenes. El Compose de F6 crea `clinerya_pc_e2e` en un volumen dedicado y
guarda la llave local de cifrado en otro volumen del proyecto.

La configuración está en `tools/e2e/stack-pc`. Se puede ejecutar desde ahí o copiar los cinco archivos a
`/home/julio_jcode/Documentos/Clinerya-wt/_briefs/stack-pc`. Desde la raíz del worktree integrado, asigna
`E2E_STACK_DIR` al directorio elegido y `CLINERYA_PC_SOURCE` a la raíz con el JAR integrado.

```bash
export CLINERYA_PC_SOURCE="$PWD"
export E2E_STACK_DIR="$PWD/tools/e2e/stack-pc"
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m

# Si hay que reconstruir la imagen, usa el JAR integrado y la imagen base local.
mvn -o package -pl clinerya-app -am -DskipTests -Djacoco.skip=true
docker build --pull=false --network=none -t clinerya-impl-backend \
  -f /home/julio_jcode/Documentos/Clinerya-1/Dockerfile.backend "$CLINERYA_PC_SOURCE"

# Requiere las imágenes locales de Postgres, RabbitMQ, antifraude y su worker.
docker compose --env-file /dev/null -f "$E2E_STACK_DIR/compose.yml" config --quiet
docker compose --env-file /dev/null -f "$E2E_STACK_DIR/compose.yml" up -d --no-build --pull never \
  postgres rabbitmq antifraud antifraud-worker backend fakepey
curl --noproxy '*' -fsS http://localhost:18082/actuator/health
```

Corre el E2E cuando el backend esté sano y las colas tengan consumidores. El preflight exige que los contenedores
pertenezcan al Compose seleccionado y que PostgreSQL sirva la base dedicada. Antifraude, RabbitMQ y PostgreSQL son los
servicios reales del stack de pruebas. El backend usa el Pey simulado por loopback en el puerto 18090.

## Probar con claves reales (DeepSeek, Gemini, OpenRouter, Telegram)

Este modo conecta el backend con las API reales. Para que Telegram acepte el webhook, inicia un túnel HTTPS público hacia el puerto local del backend:

```bash
ngrok http 18082
```

En otra terminal, conserva `CLINERYA_PC_SOURCE` apuntando a la raíz del worktree, entra a `tools/e2e/stack-pc` y recrea únicamente el backend con la URL HTTPS que ngrok asignó:

```bash
PUBLIC_BASE_URL=https://<subdominio>.ngrok-free.app docker compose --env-file /dev/null -f compose.yml -f compose.real.yml up -d --no-build --force-recreate backend
```

Con el override el backend deja de usar el servidor falso `fakeai`; ese servidor queda sin uso para DeepSeek, Gemini, OpenRouter y Telegram. Las pruebas de conexión y las operaciones que envían mensajes llamarán a los servicios reales con las claves que se escriban en la pantalla. Introduce las claves solo en la pantalla; nunca las pegues en el chat ni las guardes en archivos. Para OpenRouter, la prueba de conexión usa `GET /api/v1/key` (sin inferencia) y la conversación usa Chat Completions.

Para volver al modo de prueba, desde el mismo directorio ejecuta el comando de recreación con solo el Compose normal:

```bash
docker compose --env-file /dev/null -f compose.yml up -d --no-build --force-recreate backend
```

En el modo de prueba, el backend vuelve a dirigir Gemini, DeepSeek, OpenRouter y Telegram a `fakeai`. La clave falsa `openrouter_test_clinic_a` y el modelo elegido desde el catálogo permiten verificar el aviso obligatorio, el chequeo de clave y la respuesta `[openrouter:<modelo>]` por Telegram. El catálogo inicial está en `app.automation.agents.openrouter` y solo incluye modelos que anuncian soporte de `tools`.

## Uso

```bash
python3 tools/e2e/pey_payment_flow_e2e.py --strict
python3 tools/e2e/pey_payment_flow_e2e.py --only G,H,I,J,K --strict
python3 tools/e2e/pey_payment_flow_e2e.py --only A,B,E --keep -v
```

La corrida completa espera los dos ciclos del job B12 para D. C detiene temporalmente el Pey simulado y lo vuelve
a arrancar en su bloque de limpieza. El resumen conserva el formato `RESULTADO: … PASS, … FAIL, … HUECOS conocidos`.
El código de salida es 1 si se registra un fallo o queda incompleta la limpieza.

Variables opcionales `E2E_BASE_URL` (HTTP local), `E2E_STACK_DIR`, `E2E_FAKE_PEY_LOG`, `E2E_LOGIN_EMAIL` y
`E2E_LOGIN_PASSWORD`. Los archivos `test-webhook-secret.txt` y `test-webhook-secret-b.txt` contienen los secretos
ficticios de A y B. El script manual `send_webhook.py` admite una URL completa o la URL base del webhook con
`--webhook-key`. Usa el secreto de `--secret` o el archivo de A por defecto.

```bash
python3 -B -m unittest discover -s tools/e2e -p test_pey_local.py -v
```

## Qué siembra y cómo limpia

- Horario de atención de siete días, servicio de catálogo visible para el asistente y paciente ficticio por clínica.
- Cuenta bancaria activa de débito en MXN de Contabilidad y política de depósito fija de $150.50 con QR de 900 s.
- Con la sesión del titular de cada clínica, `PUT /credentials` y `PUT /account` de Ajustes de Pey. La cuenta
  se elige de `GET /bank-accounts` y los webhooks usan la ruta devuelta en `webhookPath`.
- Por escenario, conversación, solicitud `PENDING` y hold vigente del médico. Las citas de prueba usan fechas futuras
  y las horas civiles del stack están en UTC.

Para B, el primer E2E pasa por `/api/v1/users/register`, recupera su código del marcador `[VERIFICACION-DEV]`,
verifica el correo y habilita al titular como médico. El registro de B se reutiliza en las siguientes corridas.
J se ejecuta antes de instalar las credenciales de B.

Al empezar se limpian restos de las solicitudes de prueba. Al terminar se borran las operaciones de la corrida,
sus tickets y asientos, las credenciales de prueba y los datos transitorios relacionados. El usuario y la clínica B
permanecen en la base dedicada. `--keep` conserva los datos para diagnóstico.

## Lo que NO prueba

- Pey real (no existe sandbox) ni el envío real a Meta/WhatsApp: se verifica la fila/cola de `automation.outbound_messages`
  (quedan `FAILED` por falta de credenciales de Meta, que es lo esperado).
- Los estados transitorios `ASSESSING`/`ISSUING`/`RISK_PENDING` se observan por sondeo (informativo, `NOTA`), no se aseveran;
  su paso se prueba por sus efectos (`fraud_reviews`, `pey_charge_id`, ledger, evento consumido).
- Los plazos reales de 5 min de `close-after` y de 3 min de `orphan-after`: el escenario D envejece `updated_at` por SQL.
