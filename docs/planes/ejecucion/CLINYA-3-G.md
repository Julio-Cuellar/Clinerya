# CLINYA-3 · Frente G — política de anticipo por clínica

## 1. Cambios realizados

- Dominio (`ManageDepositPolicyUseCase`, `DepositPolicySettingsService`, `DepositPolicyView`): lectura con valores iniciales seguros; guardado validado por `DepositPolicyService`; límites de monto y QR; cuenta Pey activa para permitir `enabled=true`; mismos permisos de administrar integraciones.
- Infraestructura Payments (`DepositPolicyController`, `TransactionalDepositPolicyUseCase`, `PeySettingsConfig`): GET/PUT en `/api/v1/clinics/{clinicId}/payments/settings/deposit-policy`, respuesta con límites y persistencia/auditoría transaccional. Se reutiliza `JdbcDepositPolicyRepository` sin modificarlo.
- Frontend (`DepositPolicyForm`, `depositPolicy.ts`, `types.ts`, `api.ts`, `PeyPaymentsCard.tsx`): formulario de anticipo, bloqueo si Pey no está activo, conversión entre pesos/centavos y porcentaje/puntos base con enteros, validación de vigencia, aviso de cobros reales y respuesta del backend.
- Pruebas del dominio, controlador y tarjeta, más `tools/e2e/deposit_policy_e2e.py` y documentación en `tools/e2e/README.md`.

## 2. Pruebas ejecutadas

- Dominio focalizado: `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-payments/clinerya-payments-domain -am -Djacoco.skip=true -Dtest=DepositPolicySettingsServiceTest -Dsurefire.failIfNoSpecifiedTests=false` — **4 pruebas, 0 fallos**.
- Infra Payments requerida: `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-payments/clinerya-payments-infra -am -Djacoco.skip=true -Dmaven.test.failure.ignore=true` — **BUILD SUCCESS**; módulos requeridos completos, 428 pruebas de dominio y 223 de infraestructura sin fallos observados.
- Controlador focalizado: `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-payments/clinerya-payments-infra -am -Djacoco.skip=true -Dtest=DepositPolicyControllerTest -Dsurefire.failIfNoSpecifiedTests=false` — **2 pruebas, 0 fallos**.
- Arquitectura: `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-app -am -Djacoco.skip=true "-Dtest=*ArchTest,DomainEventTopologyTest" -Dsurefire.failIfNoSpecifiedTests=false` — **BUILD SUCCESS**.
- Frontend completo en contenedor descartable con las fuentes de este worktree y dependencias existentes: `docker run --rm --network none -v "$PWD/clinerya-frontend:/work:ro" clinerya-impl-frontend sh -lc 'cp -a /work /tmp/checkout && ln -s /app/node_modules /tmp/checkout/node_modules && cd /tmp/checkout && ./node_modules/.bin/tsc -b --force && ./node_modules/.bin/vitest run'` — **tsc correcto; 104 archivos de prueba y 508 pruebas en verde**.
- Tras el ajuste final de presentación entera: el mismo comando de contenedor con `vitest run src/modules/payments/logic/depositPolicy.test.ts src/modules/payments/components/PeyPaymentsCard.test.tsx` — **tsc correcto; 23 pruebas en verde**.
- `python3 tools/migrations/check_migrations.py` — **Migraciones OK (100 archivos, 0 nuevos)**. Sintaxis E2E validada con `python3 -c "import ast; ast.parse(open('tools/e2e/deposit_policy_e2e.py', encoding='utf-8').read())"`.
- ROJO observado: al probar la conversión porcentual, el test inicialmente esperaba `null` para `100.01`; el conversor correctamente produjo `10001` puntos base y el límite debía validarse en `validateDepositDraft`. Se corrigió esa expectativa y la prueba quedó verde. No se capturó un ROJO anterior a implementar el servicio de dominio.

## 3. No ejecutado

- `tools/e2e/deposit_policy_e2e.py`: solo se añadió y validó sintácticamente; no se ejecutó contra el stack por instrucción.
- IT de persistencia: no aplica, porque el repositorio JDBC ya implementaba lectura y upsert y no se cambió persistencia.
- Pruebas contra Pey real: no se realizaron.
- No se ejecutó JaCoCo; el toolchain del brief usa `-Djacoco.skip=true`.

## 4. Pedidos y decisiones del supervisor

- **Auditoría detallada pendiente:** `payments.pey_settings_audit` solo acepta acciones enumeradas por CHECK y no tiene columna de metadatos. No puede guardar modo ni valores de política sin ampliar el esquema. El guardado actual registra `ACCOUNT_UPDATED` como evento de auditoría genérico, sin valores de política. El brief prohíbe cambio de esquema y pide reportar columnas faltantes; se requiere decidir si se autoriza una migración/campo de metadatos o si se reduce el requisito de auditoría.
- No se modificó ninguna migración ni el esquema. La base temporal `cg_policy` se creó y se eliminó.
- No hay pedidos a otros frentes.

## 5. Mensaje de commit propuesto

**Título:** `CLINYA-3 G: configura política de anticipo por clínica`

**Cuerpo:**

`RED: pruebas del servicio, controlador y formulario para permisos, límites, cuenta activa y conversión de unidades. GREEN: 4 pruebas de dominio, 2 de controlador, 23 frontend focalizadas, suite frontend completa (508), módulos Payments y pruebas de arquitectura en verde. No se ejecutó el E2E contra el stack ni IT JDBC porque no cambió persistencia. Auditoría de valores requiere decisión sobre esquema; el estado actual solo registra ACCOUNT_UPDATED genérico.`
