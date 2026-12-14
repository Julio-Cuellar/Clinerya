# CLINYA-3 H3 — Frente A: Persistencia y estados

## Qué hice

- `V20261215_1410__payments_codi_async_issuance.sql`: agrega `QUEUED` al CHECK; crea tablas de trabajos y recibos; agrega índices READY/LEASED; mantiene `expires_at` como `TIMESTAMPTZ`. Las FK de trabajos y recibos usan `ON DELETE CASCADE`: son filas auxiliares del intent y no se borran intents en el flujo normal de producción.
- `JdbcIssuanceJobStore`: persistencia, reserva atómica de cupos, claim con fencing/`SKIP LOCKED`, heartbeat, barrera, recuperación pre-barrera, vencidos, métricas y cierre de huérfanos.
- `JdbcIssuanceReceiptStore`: persiste el primer recibo, compara hash para duplicado/conflicto y nunca reemplaza evidencia.
- `JdbcIssuanceStore`: crea intents con el estado recibido; implementa `findById` y CAS `UNKNOWN → ISSUED` para un 201 tardío.
- `PaymentJobsService`, `PaymentJobsStore`, `JdbcPaymentJobsStore`: B12 excluye `QUEUED`; ASSESSING se cierra mediante `closeOrphan`; ISSUING envejece desde `call_started_at` y no se cierra mientras el lease esté vigente. El CAS de intent y job queda en la transacción del evento.
- `AsyncIssuancePersistenceConfig`: publica ambos stores sin depender de que async esté habilitado.
- `JdbcAsyncIssuanceStoresIT`: verifica cascada de filas auxiliares y fencing generación 3. Recovery incrementa de 1 a 2; el claim de la siguiente propiedad incrementa a 3.
- `JdbcIssuanceStoreIT`, `JdbcPaymentQrReaderIT`, `CodiIssuanceFlowIT`: limpian `payment_transactions` antes de eliminar intents. La FK al ledger sigue sin cascada porque las transacciones son evidencia financiera; la limpieza solo aplica a la base temporal de pruebas.
- `payments_codi_async_issuance_schema_test.sh`: valida CHECK, índices, tablas, reglas de cascada y tipo `TIMESTAMPTZ`.
- Pruebas de dominio: transición `QUEUED` y parámetros del cierre atómico de huérfanos.

## Pruebas ejecutadas

- **ROJO PostgreSQL** — `PAYMENTS_IT_JDBC_URL=jdbc:postgresql://localhost:55432/h3a_verif PAYMENTS_IT_JDBC_USER=postgres PAYMENTS_IT_JDBC_PASSWORD=root mvn -o test -pl clinerya-payments/clinerya-payments-infra -am -Djacoco.skip=true -Dtest='*IT' -Dsurefire.failIfNoSpecifiedTests=false`: la suite falló en varios ITs al limpiar intents por filas remanentes en `payment_transactions` (`payment_transactions_intent_id_fkey`).
- **VERDE PostgreSQL** — tras limpiar las filas hijas desde los ITs, se recreó la base con `/home/julio_jcode/Documentos/Clinerya-wt/_briefs/mkdb.sh h3a_verif "$PWD"`; mismo comando con `-Dtest='*IT'`: BUILD SUCCESS, 95/95 pruebas, 0 fallas, errores u omitidas.
- **VERDE focal** — `PAYMENTS_IT_JDBC_URL=jdbc:postgresql://localhost:55432/h3a_verif PAYMENTS_IT_JDBC_USER=postgres PAYMENTS_IT_JDBC_PASSWORD=root mvn -o test -pl clinerya-payments/clinerya-payments-infra -am -Djacoco.skip=true -Dtest='JdbcIssuanceStoreIT,JdbcAsyncIssuanceStoresIT,JdbcPaymentJobsStoreIT,CodiIssuanceFlowIT,JdbcIntentSettlementIT*,JdbcPaymentIntents*IT' -Dsurefire.failIfNoSpecifiedTests=false`: BUILD SUCCESS, 34 pruebas, 0 fallas. Las fallas reportadas de alias B12 y precisión de Instant no se reprodujeron: las consultas actuales usan alias `i` en ambos SELECT con `COLUMNS`, y el fixture actual usa instantes deterministas con precisión de segundos.
- **Fencing** — el IT espera generación 3 correctamente: al expirar la primera lease recovery incrementa token 1→2 para invalidar al dueño anterior y el siguiente claim incrementa a 3 para la nueva propiedad. Mantener 2 permitiría reutilizar generación en claims consecutivos.
- **VERDE esquema** — `PATH=/home/julio_jcode/Documentos/Clinerya-wt/_briefs/pgshim:$PATH PGPORT_IT=55432 PGPASSWORD_IT=root tools/migrations/payments_codi_async_issuance_schema_test.sh`: PASS para CHECK, índices, ambas tablas, cascadas y `TIMESTAMPTZ`.
- **VERDE módulos** — `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-payments/clinerya-payments-domain,clinerya-payments-infra -am -Djacoco.skip=true -Dmaven.test.failure.ignore=true`: BUILD SUCCESS; dominio 433/433, infraestructura 226/226. Los ITs condicionados a URL quedaron omitidos en esta ejecución, pero pasaron por separado en PostgreSQL arriba.
- **VERDE arquitectura/topología** — `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-app -am -Djacoco.skip=true -Dtest='*ArchTest,DomainEventTopologyTest' -Dsurefire.failIfNoSpecifiedTests=false`: BUILD SUCCESS, 15/15.
- `python3 tools/migrations/check_migrations.py`: `Migraciones OK (101 archivos, 0 nuevos)`; el contador indica cero porque no se pasó `--base-ref`. `git diff --check`: sin errores.
- Base temporal `h3a_verif` eliminada con `docker exec clinerya-impl-postgres-1 psql -U postgres -qc "DROP DATABASE IF EXISTS h3a_verif"`.

## No ejecutado y por qué

- E2E integrado con fakepey lento: corresponde a la verificación posterior a fusionar los frentes.
- No se contactó ningún proveedor externo.

## Pedidos a otros frentes / decisiones del supervisor

- Mantener registrado el CAS de renovación de hold en H2 como pendiente posterior, según §1 del contrato.
- Confirmar el cifrado en reposo del `qr_payload` en recibos: el plan final lo describe cifrado, mientras el esquema existente de `payment_intents.qr_payload` y esta migración usan `TEXT`.

## Mensaje de commit propuesto

**Título:** `CLINYA-3 A: persiste trabajos y recibos de emisión asíncrona`

**Cuerpo:** `RED: la suite de ITs en h3a_verif chocó al limpiar intents con filas remanentes en payment_transactions. GREEN: limpieza ordenada del ledger en pruebas, cascada para tablas auxiliares H3 y 95/95 ITs, 34/34 ITs focales, schema test y arquitectura/topología 15/15. Sin ejecutar: E2E integrado con fakepey lento.`
