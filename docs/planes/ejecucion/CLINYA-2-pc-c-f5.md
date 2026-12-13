# CLINYA-2 · Frente C · F5 — Cobros con Pey (CoDi)

Se retomaron los cambios sin commitear y se completó la tarjeta de Ajustes contra el contrato F0 §4. La implementación y las pruebas enfocadas están completas. La validación con las dependencias fijadas en el lockfile queda pendiente por el entorno offline.

## Archivos

Las rutas de esta tabla son relativas a `clinerya-frontend/`.

| Archivo | Cambio |
| --- | --- |
| `src/modules/payments/types.ts` | Contrato de la vista, actualizaciones de credenciales y cuenta, clases de secreto, resultado de conexión y cuentas elegibles. Las fechas son instantes ISO-8601 y la vista solo lleva indicadores y la pista enmascarada. |
| `src/modules/payments/logic/peySettings.ts` | Etiquetas de verificación, validación de credenciales y reglas de habilitación a partir de `canActivate`, permisos y operaciones pendientes. El `PUT` de credenciales incluye solo los campos capturados. |
| `src/modules/payments/logic/peySettings.test.ts` | Verifica estados independientes, envío parcial, rechazo de espacios y de secretos con formato inválido, permisos y activación. |
| `src/modules/payments/components/PeyPaymentsCard.tsx` | Formulario de credenciales de solo escritura, URL del webhook, cuenta CoDi y activación. Usa mensajes locales en español según el código o estado de la respuesta, con etiquetas asociadas y anuncios accesibles. |
| `src/modules/payments/components/PeyPaymentsCard.test.tsx` | Verifica credenciales, carga de bancos, altas y bajas de activación, prueba de conexión y su refresco, copiar y rotar URL, quitar secretos, errores, permisos y cambio de clínica. |
| `src/modules/settings/screens/SettingsScreen.tsx` | Monta la tarjeta junto a WhatsApp con el mismo `can("MANAGE_INTEGRATIONS")`. |
| `src/modules/settings/screens/SettingsScreen.test.tsx` | Comprueba dónde se monta la tarjeta y el permiso que recibe. |
| `src/shared/api/api.ts` | Añade los siete métodos de `peySettingsApi` con el cliente compartido y la ruta por clínica. |
| `src/shared/api/api.test.ts` | Comprueba rutas, verbos y cuerpos con `fetch` simulado. |
| `src/styles.css` | Espaciado y ajuste de campos, con foco visible para teclado. El interruptor reutiliza el de WhatsApp. |

## Qué esperar en Ajustes

- En **Clínica e Integraciones → Cobros con Pey (CoDi)**, una clínica nueva ve «Sin verificar», «Esperando el primer aviso» y «Desactivados». Las instrucciones indican guardar primero la API key, pegar la URL generada en esa key del portal de Pey y guardar el secreto que entrega el portal.
- Tras guardar, los campos de contraseña quedan vacíos. Se muestra «Configurada» con la pista enmascarada para la API key y «Configurado» para el secreto. La URL de solo lectura usa `window.location.origin`, como WhatsApp. Se puede copiar y, previa confirmación, rotar. «Quitar» confirma por separado cada credencial y adopta el estado que devuelve el backend.
- La cuenta CoDi se selecciona de las cuentas elegibles de Contabilidad. La cuenta de Pey es opcional. El interruptor se habilita cuando el servidor devuelve `canActivate`. Si hay un cambio de cuenta pendiente, el texto asociado al interruptor indica que se usará la cuenta guardada hasta guardar el cambio.
- «Probar conexión» usa la API key guardada y anuncia el resultado en español. Si la prueba responde y falla la consulta posterior, conserva el resultado y anuncia el fallo de actualización. «Conexión verificada» y «Webhook recibido» reflejan los instantes de verificación devueltos por el servidor.
- Sin permiso, la tarjeta presenta el aviso de acceso al recibir 403. Si recibe una vista válida en modo de solo lectura, muestra el estado sin campos de credenciales ni acciones de edición. Los errores de carga, la ausencia de cuentas elegibles y los cambios guardados se anuncian con texto.

## Pruebas y evidencia

El registro de la ejecución interrumpida (`/tmp/clinya-2-f5.VW2EldjQ/red.log`) conserva el ROJO inicial. La lógica devolvía valores vacíos y carecía de validación, faltaba `peySettingsApi` y la prueba de la tarjeta fallaba al importar el componente ausente. El registro muestra 10 pruebas fallidas y un archivo que falló al importar. `green.log` registra 27 pruebas en verde tras la primera implementación. Esos registros conservan la salida del runner, con los argumentos originales sin recuperar.

En la reanudación, `npx vitest run` y `npx tsc -b` se intentaron desde `clinerya-frontend` con `npm_config_offline=true npm_config_yes=false`. Ambos devolvieron `npx: command not found`. Usé la copia de validación en `/tmp/clinya-2-f5.VW2EldjQ`, la instalación local de Node 24.24.0 y los binarios disponibles de Vitest 5.1.0 y TypeScript 5.9.3. El lockfile fija Vitest 4.1.12 y `@stomp/stompjs` 7.5.0. El enlace `node_modules` del worktree carece de ambos. Se verificó el contenido de `src/` de la copia contra el worktree.

Los siguientes comandos de frontend se ejecutaron desde dicha copia, salvo donde se indica `with-double`, con este `PATH`:

```bash
export PATH=/home/julio_jcode/.cache/codex-runtimes/codex-primary-runtime/dependencies/node/bin:$PATH
```

| Validación | Comando exacto de prueba | Resultado |
| --- | --- | --- |
| Base recuperada | `node node_modules/vitest/vitest.mjs run src/modules/payments src/modules/settings/screens/SettingsScreen.test.tsx src/shared/api/api.test.ts --maxWorkers=1 --testTimeout=15000` | 38/38 antes de completar los cambios de reanudación. |
| ROJO → VERDE de reanudación | `node node_modules/vitest/vitest.mjs run src/modules/payments/components/PeyPaymentsCard.test.tsx --maxWorkers=1 --testTimeout=15000` | ROJO con 2 fallos esperados y 13 pases. Faltaba indicar la cuenta guardada al cambiar el interruptor y el mensaje de fallo de refresco era ambiguo tras una prueba exitosa. VERDE con 15/15 tras corregir ambos puntos. |
| F5 final y cobertura V8 | `node node_modules/vitest/vitest.mjs run src/modules/payments src/modules/settings/screens/SettingsScreen.test.tsx src/shared/api/api.test.ts --maxWorkers=1 --testTimeout=15000 --coverage.enabled --coverage.include='src/modules/payments/**' --coverage.include=src/shared/api/api.ts --coverage.include=src/modules/settings/screens/SettingsScreen.tsx --coverage.reporter=text --coverage.reporter=lcovonly --coverage.reportsDirectory=coverage-resume-final` | 43/43 en 4 archivos, con dobles de la API de Pey. En el código nuevo, LCOV registra 154/155 líneas ejecutables (99,35 %) y 171/191 ramas (89,53 %). Incluye la tarjeta y la lógica, y las líneas añadidas en los archivos compartidos. |
| Proyecto completo sin doble STOMP | `node node_modules/vitest/vitest.mjs run --maxWorkers=2 --testTimeout=15000` | 488 pruebas pasaron en 98 archivos antes de añadir los últimos cuatro casos de cobertura. `AppShell.test.tsx` quedó sin ejecutar porque Vite no pudo resolver `@stomp/stompjs`. |
| Proyecto completo con doble STOMP temporal (`with-double`) | `node node_modules/vitest/vitest.mjs run --maxWorkers=2 --testTimeout=15000` | 496/496 pruebas en 99 archivos con el código final. La copia usa un doble que lanza si se intenta instanciar el transporte y que queda fuera del worktree. |
| TypeScript sin doble STOMP | `node node_modules/typescript/bin/tsc -b --force` | Salida 2 por el paquete faltante (`TS2307`) y el parámetro de su callback sin tipo inferido (`TS7006`), ambos en `useRealtimeTopic.ts`. |
| TypeScript con doble STOMP temporal (`with-double`) | `node node_modules/typescript/bin/tsc -b --force` | Salida 0. La copia de prueba aporta una declaración local para el transporte existente. |
| Arquitectura (raíz del worktree) | `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-app -am -Djacoco.skip=true -Dtest='*ArchTest,DomainEventTopologyTest' -Dsurefire.failIfNoSpecifiedTests=false` | `BUILD SUCCESS`. 15 pruebas en verde, incluidas las 6 de `PaymentsIsolationArchTest` y las 3 de `DomainEventTopologyTest`. |

## Validaciones pendientes y alcance

- Quedan pendientes Vitest y TypeScript completos con las dependencias fijadas del repositorio. `package.json` carece de script de lint.
- El recorrido en navegador integrado queda a cargo del supervisor con F4 incorporada y Pey simulado. F5 no incluye servidor de desarrollo conectado al backend real, servicios externos, cobros, F6, migraciones ni ITs de PostgreSQL. La fase carece de módulos Java propios.
- `clinerya-frontend/node_modules` es el enlace preexistente que Git lista como no rastreado. Se conserva fuera del commit propuesto.

## Pedidos a otros frentes y decisiones del supervisor

- **Frente B.** Confirmar en la integración que omitir `peyAccountRef` al guardar una cuenta elimina la referencia opcional anterior, y cómo queda `active` si se quita el secreto del webhook de una clínica activa o la cuenta deja de ser elegible. Si llega `active=true` junto con `canActivate=false`, la tarjeta muestra el estado activo del servidor con el interruptor bloqueado según el brief.
- **Supervisor.** Ejecutar las validaciones con las dependencias del lockfile y revisar en el navegador el copiado de URL bajo el origen que se expondrá a Pey y el estado «Webhook recibido» con el webhook simulado. El contrato actual exige `MANAGE_INTEGRATIONS` también en `GET`, por lo que al usuario sin permiso le corresponde el aviso del 403.

## Mensaje de commit propuesto

```text
CLINYA-2 Pey por clinica F5: configura cobros CoDi desde Ajustes

Agrega la tarjeta por clínica con credenciales de solo escritura, URL del
webhook, cuenta CoDi y activación controlada por el permiso de integraciones.

RED: faltaban la tarjeta, las rutas y la lógica de configuración. Al retomar,
fallaron el aviso sobre la cuenta guardada y el mensaje de error al refrescar
el estado de una prueba de conexión exitosa.

GREEN: 43 pruebas enfocadas con Vitest local y 15 de arquitectura. Cobertura
del código nuevo de 99,35 % en líneas y 89,53 % en ramas. En la copia temporal,
496 pruebas y TypeScript en verde con el doble de STOMP.

Pendientes: Vitest y TypeScript con las dependencias del lockfile y recorrido
en navegador con F4 integrada y Pey simulado.
```
