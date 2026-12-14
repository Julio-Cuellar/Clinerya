# CLINYA-3 DP2-A — Persistencia de acciones del personal

## 1. Cambios por archivo

- `clinerya-app/src/main/resources/db/migration/V20261216_0910__payments_staff_actions.sql`: crea `payments.payment_staff_actions` de forma aditiva, con columnas del record, validaciones de tipo/estado/llave/hash/nota/importe y los cuatro índices definidos en el contrato. Fechas con zona, importes en centavos, sin texto libre expuesto en la línea de tiempo. No modifica `expires_at`.
- `clinerya-payments/clinerya-payments-infra/src/main/java/com/jclinical/payments/infra/adapters/out/persistence/JdbcPaymentStaffActions.java`: implementa lectura por clínica, inserción idempotente con `ON CONFLICT (clinic_id, idempotency_key) DO NOTHING`, recuentos, última solicitud y cierre condicional idempotente. El índice parcial de reemisión activa se traduce a `ActionInProgressException`.
- `.../JdbcResendFacts.java`: toma `payment_intents` con `FOR UPDATE`, filtra por clínica, carga expiración QR del job/intent y detecta pago por estado/campos pagados, ledger o webhook asociado.
- `.../config/DigitalPaymentsPersistenceConfig.java`: registra los beans de los dos puertos nuevos.
- `.../persistence/JdbcDigitalPaymentsReader.java`: suma a la línea de tiempo un evento ACTION para la solicitud y, si ya terminó, otro para el resultado; no incluye la nota ni datos de QR.
- Pruebas: `JdbcPaymentStaffActionsIT`, casos ACTION añadidos a `JdbcDigitalPaymentsReaderIT`, `DigitalPaymentsPersistenceConfigTest` y `tools/migrations/payments_staff_actions_schema_test.sh`.

## 2. Pruebas y resultados (ROJO → VERDE)

- **ROJO de esquema:** `PATH=/home/julio_jcode/Documentos/Clinerya-wt/_briefs/pgshim:$PATH PGPORT_IT=55432 PGPASSWORD_IT=root bash tools/migrations/payments_staff_actions_schema_test.sh` falló porque aún no existía `V20261216_0910__payments_staff_actions.sql`.
- **ROJO de JDBC:** `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; AUTOMATION_IT_JDBC_URL=jdbc:postgresql://localhost:55432/dp2a_clinerya AUTOMATION_IT_JDBC_USER=postgres AUTOMATION_IT_JDBC_PASSWORD=root mvn -o test -pl clinerya-payments/clinerya-payments-infra -am -Djacoco.skip=true -Dtest=JdbcPaymentStaffActionsIT -Dsurefire.failIfNoSpecifiedTests=false` falló al compilar porque faltaban `JdbcPaymentStaffActions` y `JdbcResendFacts`.
- **VERDE de esquema:** el mismo comando del script pasó: `PASS: esquema, checks y unicidad de acciones de pagos`.
- **VERDE de pruebas específicas y cobertura:** `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; AUTOMATION_IT_JDBC_URL=jdbc:postgresql://localhost:55432/dp2a_clinerya AUTOMATION_IT_JDBC_USER=postgres AUTOMATION_IT_JDBC_PASSWORD=root mvn -o test -pl clinerya-payments/clinerya-payments-infra -am -Dtest=JdbcPaymentStaffActionsIT,JdbcDigitalPaymentsReaderIT,DigitalPaymentsPersistenceConfigTest -Dsurefire.failIfNoSpecifiedTests=false` terminó `BUILD SUCCESS`, 10 pruebas sin fallos. JaCoCo: `JdbcPaymentStaffActions` 378/404 instrucciones (93,6 %), `JdbcResendFacts` 62/64 (96,9 %) y `JdbcDigitalPaymentsReader` 1016/1055 (96,3 %).
- **VERDE de módulos completos:** `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; AUTOMATION_IT_JDBC_URL=jdbc:postgresql://localhost:55432/dp2a_clinerya AUTOMATION_IT_JDBC_USER=postgres AUTOMATION_IT_JDBC_PASSWORD=root mvn -o test -pl clinerya-payments/clinerya-payments-infra -am -Djacoco.skip=true` terminó `BUILD SUCCESS`; 467 pruebas en Payments Domain y 256 en Payments Infra sin fallos.
- **VERDE de arquitectura/topología:** `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-app -am -Djacoco.skip=true -Dtest='*ArchTest,DomainEventTopologyTest' -Dsurefire.failIfNoSpecifiedTests=false` terminó `BUILD SUCCESS`; 15 pruebas sin fallos.
- **VERDE de migraciones:** `python3 tools/migrations/check_migrations.py` informó `Migraciones OK (105 archivos, 0 nuevos)`.

## 3. No ejecutado

- No corrí una prueba de integración de punta a punta del reenvío: los servicios/listeners de B y D y el flujo de interfaz de C pertenecen a otros frentes.
- No se ejecutó toda la suite de `clinerya-app`; sí se ejecutó el selector obligatorio de `*ArchTest` y `DomainEventTopologyTest`.

## 4. Pedidos a otros frentes / decisiones

- **B/D:** al cerrar una acción, persistir `outcomeCode` como código estable de resultado, sin incluir texto libre ni datos del paciente/QR; `JdbcDigitalPaymentsReader` lo presenta en la entrada ACTION.
- **Decisión del supervisor:** el contrato define `hasPayment` como transacción, recibo o webhook, pero `payment_issuance_receipts` existente guarda la respuesta de emisión del QR, no un recibo de pago. La implementación excluye esa tabla para evitar que toda acción se rechace tras emitir el QR; considera pago el ledger, los campos pagados del intent o un webhook vinculado. Confirmar si existe otra fuente durable de recibos de pago que deba agregarse.
- La base temporal `dp2a_clinerya` se creó con el helper indicado, se recreó tras añadir la migración y se eliminó al terminar.

## 5. Mensaje de commit propuesto

`CLINYA-3 A: persistir acciones de pagos digitales`

Agrega migración, stores JDBC para acciones y hechos bloqueados de reenvío, beans de persistencia y entradas ACTION en la línea de tiempo.

RED: las pruebas de esquema y compilación fallaron primero por migración/adaptadores ausentes. GREEN: ITs temporales, cobertura JaCoCo (93,6–96,9 % en adaptadores nuevos), módulos Payments completos y pruebas ARCH/topología pasaron.

No ejecutada la integración punta a punta: faltan los cambios de B/C/D en este worktree.
