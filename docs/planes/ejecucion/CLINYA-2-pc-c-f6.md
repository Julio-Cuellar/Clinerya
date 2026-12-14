# CLINYA-2 · Frente C · F6 · Preparación del E2E

## Cambios por archivo

| Archivo | Cambio |
|---|---|
| `tools/e2e/pey_payment_flow_e2e.py` | Inicia sesión como titular, configura Pey mediante `PUT /credentials` y `PUT /account` y firma contra el `webhookPath` devuelto. Conserva A–E, incluido A4b, e incorpora F y G–K. Usa una cuenta de Contabilidad elegible por clínica, registra B por la API pública y comprueba la emisión, el aislamiento, el fallo de configuración y la confidencialidad. El modo estricto convierte H1–H4 en fallos ordinarios y conserva los totales. Acota el preflight al Compose elegido y evita imprimir cuerpos, códigos o valores sensibles al diagnosticar fallos. |
| `tools/e2e/README.md` | Documenta arranque con imágenes locales, configuración, verificación estricta, uso del firmador y limpieza. |
| `tools/e2e/stack-pc/compose.yml` | Conserva proyecto y puertos. Retira las dos credenciales globales y mantiene Pey en loopback. Configura las dos claves del doble y material ficticio para `FieldCipher` mediante las propiedades de Spring. Usa una base E2E y un volumen de llaves dedicados. El emisor de correo de registro queda en modo desarrollo. |
| `tools/e2e/stack-pc/fake_pey.py` | Valida la lista `FAKE_PEY_KEYS` antes de procesar POST. Devuelve 404 con una llave válida para una consulta inexistente y conserva el listado vacío para un QR conocido de la clínica emisora. Registra monto, TTL, ID de intent y huella de cuatro caracteres, con importes decimales exactos. |
| `tools/e2e/stack-pc/send_webhook.py` | Admite `--secret` y `--webhook-key` y conserva el archivo de A como secreto predeterminado. Firma en loopback y muestra el estado HTTP. |
| `tools/e2e/stack-pc/test-webhook-secret.txt`, `test-webhook-secret-b.txt` | Dos valores de prueba, generados a partir de texto inventado y codificados en Base64 con prefijo `whsec_`. |
| `tools/e2e/test_pey_local.py` | Pruebas de regresión del doble autenticado, el lector de huellas, el firmador y la salida estricta. |
| `docs/planes/ejecucion/CLINYA-2-pc-c-f6.md` | Informe de preparación y evidencia previa a integración. |

La copia está lista dentro de los archivos autorizados de `tools/e2e`. El destino pedido en `_briefs/stack-pc` todavía no existía y su padre estaba montado en solo lectura. La solicitud de escalación para ejecutar `mkdir -p /home/julio_jcode/Documentos/Clinerya-wt/_briefs/stack-pc` devolvió `Rejected("approval request failed")`. El README admite ejecutar la copia versionable o usar el destino pedido cuando el supervisor lo cree.

## Pruebas y resultados reales

| Etapa | Comando ejecutado desde el worktree | Resultado |
|---|---|---|
| ROJO inicial | `E2E_STACK_DIR=../_briefs/stack python3 -B -m unittest discover -s tools/e2e -p test_pey_local.py -v` | Salida 1. Cuatro pruebas, cinco fallos de subpruebas y un error. El doble anterior devolvía 401 para ambas claves del fixture donde se esperaba 201 o 404. El POST no autorizado con JSON inválido cerró la conexión durante el parseo. El modo estricto registraba la regresión en el contador HUECO. |
| ROJO del firmador | `E2E_STACK_DIR=../_briefs/stack PYTHONPATH=tools/e2e python3 -B -m unittest test_pey_local.WebhookSenderTest -v` | Salida 1. El firmador anterior envió el POST a la ruta sin clave, pese a recibir `--webhook-key`. |
| VERDE local | `python3 -B -m unittest discover -s tools/e2e -p test_pey_local.py -v` | 7/7. Claves válidas e inválidas, 404, consultas de QR por clave, push, huellas, importes exactos, firma con argumentos y con archivo predeterminado, modo estricto. |
| Compilación Python | `PYTHONPYCACHEPREFIX=/tmp/clinya-2-pc-f6-pycache python3 -m py_compile tools/e2e/pey_payment_flow_e2e.py tools/e2e/test_pey_local.py tools/e2e/stack-pc/fake_pey.py tools/e2e/stack-pc/send_webhook.py` | Salida 0. |
| Compose | `CLINERYA_PC_SOURCE="$PWD" docker compose --env-file /dev/null -f tools/e2e/stack-pc/compose.yml config --quiet` | Salida 0. Validó configuración sin levantar servicios. |
| Selector inválido | `python3 -B tools/e2e/pey_payment_flow_e2e.py --only Z --strict` | Salida 2 esperada. Rechaza el escenario inexistente antes de consultar el stack. |
| Arquitectura sobre la rama F5 | `JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m mvn -o test -pl clinerya-app -am -Djacoco.skip=true -Dtest='*ArchTest,DomainEventTopologyTest' -Dsurefire.failIfNoSpecifiedTests=false` | `BUILD SUCCESS`, 15/15. `PaymentsIsolationArchTest` 6/6 y `DomainEventTopologyTest` 3/3. |
| Diff | `git diff --check` | Salida 0. |

El trazado de líneas con la biblioteca estándar durante la suite local midió 85/87 (97.7 %) en `fake_pey.py` y 49/61 (80.3 %) en `send_webhook.py`. La revisión de los fixtures confirmó el uso exclusivo de claves ficticias y secretos derivados de texto de prueba. La validación local se mantuvo en loopback.

## Pendiente de ejecución

- El stack y `python3 tools/e2e/pey_payment_flow_e2e.py --strict` quedan para el supervisor con F1–F6 integrados. La corrida A–K y la cobertura de los cambios del orquestador E2E dependen de ese backend. Estas pruebas quedan en preparación.
- El cambio solo contiene Python, Compose y documentación. Se ejecutó la suite local de F6 completa y la selección Maven de arquitectura y topología. Queda pendiente la suite Maven completa del reactor integrado.
- F6 carece de migraciones o IT de Java propios. La comprobación SQL de K usa la base dedicada al ejecutar el E2E con las migraciones integradas.

## Pedidos a otros frentes y decisiones del supervisor

1. Ejecutar desde `tools/e2e/stack-pc` o copiar sus cinco archivos a `_briefs/stack-pc` y ajustar `E2E_STACK_DIR`. El corte entre ambos stacks debe conservar los volúmenes del stack anterior.
2. Confirmar en la corrida integrada el alta y la habilitación del titular de B, la selección de cuentas de débito MXN, las formas de respuesta de Ajustes y la lectura de `last_error=CLINIC_MISMATCH` tras el procesamiento. Estos nombres se cotejaron con el código local disponible de A/B y con el contrato.
3. Frente A y supervisor. El plan §2.3 propone abrir un caso de revisión también en cruces de clínica. Al revisar F3, el camino visto registra `CLINIC_MISMATCH` en la bandeja y descarta la liquidación. H comprueba ese comportamiento y la ausencia de efectos financieros. Confirmar en integración si se exige un caso adicional antes del cierre.
4. Confirmar el retiro de la ruta sin clave según §3 del contrato. El Compose de F6 omite el secreto de entorno y el E2E usa la ruta con clave. La línea base del worktree traía A–E y las comprobaciones de imagen dentro de A. Se asignó F a la prueba de conexión de solo lectura del contrato.

## Mensaje de commit propuesto

```text
CLINYA-2 Pey por clinica F6: preparar E2E estricto de dos clínicas

Configura credenciales por la API de Ajustes y firma en la ruta de cada
clínica. Añade un Pey simulado con varias claves, huellas en logs y
escenarios de aislamiento, falta de credenciales y cifrado.

RED: el doble original devolvía 401 a las claves de prueba, el firmador
omitía la clave de URL y strict seguía contando HUECO.
GREEN: 7 pruebas locales, compilación Python y configuración Compose.
Arquitectura y topología: 15 pruebas en verde sobre la rama F5.

Pendientes: el stack y el E2E A–K con el backend integrado, la suite
Maven completa del reactor integrado y la copia externa a _briefs/stack-pc.
```
