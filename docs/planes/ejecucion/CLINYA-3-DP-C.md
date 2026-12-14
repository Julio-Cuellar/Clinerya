# CLINYA-3 DP — Frente C (frontend)

## 1. Cambios realizados

- `clinerya-frontend/src/modules/accounting/digital-payments/types.ts`: tipos para filas, resumen, detalle, acciones informativas y eventos de la línea de tiempo conforme al JSON de §3.
- `logic.ts`: filtros en query string, fechas UTC con `to` exclusivo, conversión de MXN a centavos, formato de importes/edad y reconocimiento de errores.
- `DigitalPaymentsPanel.tsx`: filtros por estado múltiple, fecha, importe, paciente, solicitud y error; lista paginada, contadores, estados vacío/cargando/error y navegación al detalle.
- `DigitalPaymentsSummaryCards.tsx`: tarjetas de UNKNOWN, ISSUE_FAILED, REVIEW_REQUIRED, cola, edad del trabajo más viejo y casos abiertos; muestra también trabajos en vuelo.
- `DigitalPaymentDetail.tsx` y `PaymentTimeline.tsx`: detalle con `errorSummary`, `maskedChargeRef` tal cual, importes desde centavos, acciones solo informativas y eventos con origen, severidad, icono y fecha UTC. No se lee ni renderiza `qrPayload`/texto QR.
- `digital-payments.css`: estilos adaptables y estados visuales accesibles del panel.
- `clinerya-frontend/src/shared/api/api.ts`: `digitalPaymentsApi` para lista, resumen y detalle bajo la ruta por clínica.
- `clinerya-frontend/src/modules/accounting/screens/ContabilidadScreen.tsx`: tab «Pagos digitales», rutas `/contabilidad/pagos-digitales[/<intentId>]`, navegación atrás/adelante y control de `VIEW_ACCOUNTING`.
- `clinerya-frontend/src/app/AppShell.tsx`: pasa permisos de clínica a Contabilidad.
- Pruebas añadidas en `digital-payments/logic.test.ts`, `PaymentTimeline.test.tsx`, `DigitalPaymentsPanel.test.tsx`; `ContabilidadScreen.test.tsx` cubre rutas del panel y del detalle. Los fixtures de timeline/detalle incluyen una trampa `qrPayload`.

## 2. Pruebas y resultados

No se pudo completar el ciclo ROJO → VERDE: el worktree no tiene `npx` ni `npm` en PATH y faltan `vitest`, `@testing-library/react`, `@testing-library/user-event` y `@stomp/stompjs` de `node_modules`. No instalé ni descargué dependencias.

- ROJO inicial: `cd clinerya-frontend && npx vitest run src/modules/accounting/digital-payments` — exit 127, `/bin/bash: npx: command not found`; no llegó a recolectar pruebas.
- Comando de cobertura: `npx vitest run src/modules/accounting --coverage` — exit 127, `npx: command not found`. Cobertura real: no calculada.
- Suite completa: `npx vitest run` — exit 127, `npx: command not found`. Cantidad de pruebas aprobadas/fallidas y fallos previos ajenos: no determinables.
- Build solicitado: `npm run build` — exit 127, `npm: command not found`.
- `COREPACK_ENABLE_NETWORK=0 PATH=/usr/lib/chatgpt/resources/cua_node/bin:/usr/lib/chatgpt/resources/cua_node/lib/node_modules/corepack/shims:$PATH npx --no-install vitest run src/modules/accounting --coverage` — exit 1 antes de ejecutar; Corepack intentó resolver npm en el registry y la red está deshabilitada. No se instaló nada.
- El mismo bloqueo ocurrió con `COREPACK_ENABLE_NETWORK=0 PATH=/usr/lib/chatgpt/resources/cua_node/bin:/usr/lib/chatgpt/resources/cua_node/lib/node_modules/corepack/shims:$PATH npx --no-install vitest run` y `COREPACK_ENABLE_NETWORK=0 PATH=/usr/lib/chatgpt/resources/cua_node/bin:/usr/lib/chatgpt/resources/cua_node/lib/node_modules/corepack/shims:$PATH npm run build`.
- Build directo: `/usr/lib/chatgpt/resources/cua_node/bin/node node_modules/vite/bin/vite.js build` — Vite transformó 6,269 módulos y falló al resolver `@stomp/stompjs` desde `src/modules/automation/realtime/useRealtimeTopic.ts`.
- TypeScript dirigido: `/usr/lib/chatgpt/resources/cua_node/bin/node node_modules/typescript/bin/tsc -p /tmp/clin-dp-tsconfig.json --pretty false` — no reportó errores en los archivos de runtime del frente C; terminó con error por `@stomp/stompjs` ausente y el error derivado de tipo implícito en `useRealtimeTopic.ts`.
- `git diff --check` — sin errores.

No se declara VERDE ni cobertura ≥80 %: las herramientas/dependencias locales ausentes impidieron medirlos.

## 3. No ejecutado

- Vitest de Contabilidad, cobertura del módulo y suite completa, porque falta el ejecutable y el paquete `vitest` junto con sus dependencias de pruebas.
- Build completo, porque faltan `npm` en PATH y `@stomp/stompjs` en el árbol local. No se usó acceso a red ni instalación.
- Conteo de fallos preexistentes: no disponible al no arrancar Vitest.

## 4. Pedidos a otros frentes / decisiones

- Ningún cambio de contrato solicitado a A, B o D. Supervisor: repetir Vitest, cobertura y build en un entorno con las dependencias ya provisionadas; verificar allí el umbral de 80 % y los resultados de la suite.

## 5. Mensaje de commit propuesto

**CLINYA-3 C: agrega panel de consulta de pagos digitales**

RED: se agregaron pruebas de lógica, panel, timeline y rutas; no pudieron ejecutarse porque `npx`/Vitest no están disponibles localmente.
GREEN: implementación de solo lectura lista; build parcial de Vite transformó 6,269 módulos, pero el build completo y la cobertura quedan pendientes por dependencias ausentes (`@stomp/stompjs`, Vitest y Testing Library).

## Verificación del supervisor (posterior al informe del agente)
El agente no pudo ejecutar Vitest porque el host no tiene `node`. El supervisor corrió las pruebas en un contenedor `node:24-slim` sin red con el
`node_modules` de la imagen local `clinerya-impl-frontend`:
- 3 pruebas del propio frente estaban mal escritas y se corrigieron (la consulta se inspecciona como `URLSearchParams`; el texto «Acciones disponibles…»
  vive dentro de un párrafo; la etiqueta de la fuente `PEY_CALL` se muestra como «Pey»). Sin tocar los componentes.
- `npx vitest run src/modules/accounting`: 4 archivos, 24 pruebas en verde. `npx tsc -b`: sin errores.
- Cobertura de `digital-payments/`: 89,47 % sentencias, 78,63 % ramas, 72,72 % funciones, 90,81 % líneas.
- Suite completa: 515 de 521 en verde; los 6 fallos eran `Test timed out in 5000ms` en pruebas ajenas distintas en cada corrida (carga de CPU ~13 con otros agentes
  corriendo). Esas mismas 6 pasan sin los cambios del frente (74/74) y las de Contabilidad pasan con `--testTimeout=30000` (15/15).
