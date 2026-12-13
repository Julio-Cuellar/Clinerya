# CLINYA-3 · Frente D — Frontend

## 1. Cambios realizados

- `src/modules/automation/types.ts`: contratos para Gemini/DeepSeek, modelos, aviso de datos, resultado de conexión actualizado, Telegram y canal opcional en chats. Añadí `DEEPSEEK_API_KEY` a `SecretKind`.
- `src/shared/api/api.ts`: `updateAgent` en `/settings/agent`; eliminé `updateGemini`; añadí las llamadas de lectura, credenciales, conexión, prueba, rotación de URL y eliminación de Telegram.
- `src/modules/automation/components/AgentSelector.tsx`: selector con las dos opciones de proveedor, modelos por proveedor, aviso para DeepSeek, estado de clave enmascarada y borradores independientes por agente. Los errores se muestran con mensajes fijos para evitar filtrar credenciales.
- `src/modules/automation/components/TelegramChannelCard.tsx`: token de escritura única, URL copiable, guardar, conectar, probar, rotar con advertencia, quitar y estados del webhook. Errores con mensajes seguros.
- `src/modules/automation/components/WhatsAppAssistantCard.tsx`: quité el paso Gemini, integré el agente y la lista Agregar canal, mantuve los pasos Meta y añadí la tarjeta Telegram. La prueba muestra WhatsApp solo cuando `whatsappTested` es verdadero y presenta el agente activo con `role="status"`.
- `src/modules/automation/components/ChatChannelBadge.tsx` y `src/modules/automation/screens/WhatsAppChatsScreen.tsx`: insignia WhatsApp/Telegram cuando viene el canal; sin insignia cuando falta.
- `src/modules/automation/logic/assistant.ts`: el estado de pasos usa el agente activo y su verificación. Actualicé `logic/assistant.test.ts` al contrato nuevo.
- Pruebas nuevas: `AgentSelector.test.tsx`, `TelegramChannelCard.test.tsx`, `WhatsAppAssistantCard.test.tsx` y `ChatChannelBadge.test.tsx`.

## 2. Pruebas y resultados

**ROJO observado antes de implementar los componentes:**

```sh
docker run --rm --entrypoint sh -v "$PWD/clinerya-frontend/src:/app/src:ro" clinerya-impl-frontend -c 'node node_modules/vitest/vitest.mjs run --maxWorkers=2 --testTimeout=15000 src/modules/automation/components/AgentSelector.test.tsx src/modules/automation/components/TelegramChannelCard.test.tsx'
```

Resultado: 2 suites fallidas porque no se resolvían los imports `./AgentSelector` y `./TelegramChannelCard`; ambos componentes aún no existían.

**VERDE dirigido después de implementar:**

```sh
docker run --rm --entrypoint sh -v "$PWD/clinerya-frontend/src:/app/src:ro" clinerya-impl-frontend -c 'node node_modules/vitest/vitest.mjs run --maxWorkers=2 --testTimeout=15000 src/modules/automation/components/AgentSelector.test.tsx src/modules/automation/components/TelegramChannelCard.test.tsx src/modules/automation/components/WhatsAppAssistantCard.test.tsx src/modules/automation/components/ChatChannelBadge.test.tsx'
```

Resultado: 4 archivos y 5 pruebas pasaron.

```sh
docker run --rm --entrypoint sh -v "$PWD/clinerya-frontend/src:/app/src:ro" clinerya-impl-frontend -c 'node node_modules/typescript/bin/tsc -b --force'
```

Resultado: salida 0, sin errores de TypeScript.

```sh
docker run --rm --entrypoint sh -v "$PWD/clinerya-frontend/src:/app/src:ro" clinerya-impl-frontend -c 'node node_modules/vitest/vitest.mjs run --maxWorkers=2 --testTimeout=15000'
```

Resultado final: 103 archivos, 501 pruebas pasaron. La primera ejecución de la suite con timeout predeterminado de 5 s tuvo 7 timeouts en pruebas existentes de Contabilidad y Agenda; la repetición a 15 s pasó completa.

Cobertura de los componentes nuevos medidos (`AgentSelector`, `TelegramChannelCard`, `ChatChannelBadge`): 86.8% sentencias, 92.3% líneas. Comando ejecutado:

```sh
docker run --rm --entrypoint sh -v "$PWD/clinerya-frontend/src:/app/src:ro" clinerya-impl-frontend -c 'node node_modules/vitest/vitest.mjs run --maxWorkers=2 --testTimeout=15000 --coverage --coverage.reporter=text --coverage.include=src/modules/automation/components/AgentSelector.tsx --coverage.include=src/modules/automation/components/TelegramChannelCard.tsx --coverage.include=src/modules/automation/components/ChatChannelBadge.tsx src/modules/automation/components/AgentSelector.test.tsx src/modules/automation/components/TelegramChannelCard.test.tsx src/modules/automation/components/ChatChannelBadge.test.tsx'
```

`git diff --check`: salida 0.

## 3. No ejecutado

- No hice pruebas manuales con cuentas reales ni llamadas a Gemini, DeepSeek, Telegram, Meta o sus APIs, según las reglas del brief.
- No ejecuté integración contra un backend levantado: los contratos se probaron con dobles del frontend; el backend de los frentes A–C aún debe integrarse.
- El skill `ecc:tdd-workflow` no estaba disponible en el catálogo de skills de este entorno. Apliqué la secuencia de prueba fallida, implementación mínima y prueba verde descrita en el brief.

## 4. Pedidos a otros frentes / decisiones

- Frente A: entregar `agents` con ambos proveedores en orden Gemini/DeepSeek y respetar `activeAgent`, `modelListed`, `requiresDataNotice`, `dataNoticeAcceptedAt`; aceptar `PUT /settings/agent` y el nuevo resultado de `POST /settings/test-connection`.
- Frente C: implementar las rutas Telegram consumidas aquí y devolver `webhookPath`, `webhookRegistered`, `verifiedAt` y `webhookVerifiedAt` sin incluir el token en respuestas ni errores.
- Supervisor: el brief exige el informe en `docs/planes/ejecucion/`, pero también prohíbe escribir fuera de `clinerya-frontend/**`. Dejé esta copia dentro del subárbol permitido: `clinerya-frontend/docs/planes/ejecucion/CLINYA-3-frontend.md`.

## 5. Mensaje de commit propuesto

**Título:** `CLINYA-3 frontend: agrega selección de agente y canal Telegram`

**Cuerpo:**

```text
RED: añadí primero pruebas para selector de agente y Telegram; fallaron al no existir los componentes.
GREEN: implementé tipos y API de los contratos, selección Gemini/DeepSeek, canales WhatsApp/Telegram, resultados accesibles y distintivo de canal en chats.
Verificación: 103 archivos / 501 pruebas Vitest, TypeScript y cobertura dirigida de componentes nuevos (86.8% sentencias).
No ejecutado: pruebas con proveedores reales ni integración contra backend conectado.
```
