# CLINYA-2-fix-schema-scripts: arreglo de los scripts de prueba de esquema (W3, ola 2)

Rama `CLINYA-2-fix-schema-scripts`. Solo se editaron scripts de `tools/migrations/`; ninguna migracion aplicada se modifico.
Ejecucion contra PostgreSQL real (contenedor `clinerya-impl-postgres-1` via shim de psql/createdb/dropdb):
`PATH=<shim>:$PATH bash tools/migrations/<nombre>_schema_test.sh`.

## Resultado por script (antes -> despues, y dos corridas seguidas)

| Script | Antes | Causa | Despues (corrida 1 / corrida 2) |
|---|---|---|---|
| payments_m2 | OK | - | exit 0 / exit 0 (8 PASS) |
| cash_pey_source | OK | - | exit 0 / exit 0 (3 PASS) |
| payments_m_unknown | FAIL (`source_event_id` no existe) | `insert_intent` siempre nombraba la columna `source_event_id`, que crea M-unknown; los escenarios B y C la usan sobre una base solo con M2 | exit 0 / exit 0 (26 PASS) |
| payments_m1 | FAIL en «modo desconocido se rechaza» | el CHECK `ck_deposit_policies_amount` tambien rechaza cualquier modo desconocido y PostgreSQL reporta el primer CHECK por orden alfabetico (`amount` < `mode`), asi que `ck_deposit_policies_mode` nunca aparece | exit 0 / exit 0 (28 PASS) |
| payments_m_casos | FAIL (`payments.pey_webhook_inbox` no existe) | `payments_m_casos_check.sql` lee la bandeja de M3 y el script no aplicaba M3 | exit 0 / exit 0 (29 PASS) |
| automation_m5 | FAIL (`automation.agent_pending_actions` no existe) | V74 altera `agent_pending_actions`, que crea V68; el script solo aplicaba V60 y V74 | exit 0 / exit 0 (7 PASS) |

Salida real de cada corrida: 0 lineas `FAIL`, y el numero de `PASS` de la tabla. Todas las corridas finalizan con el mensaje `Resultado: todas las comprobaciones de ... pasaron` (m2, m_unknown, m1, m_casos), `OK: M5 validada sobre base con datos previos` (m5) y `PASS: PEY sin caja/empleado y CODI aceptados; ...` (cash_pey_source).

## Cambios

- `payments_m_unknown_schema_test.sh`: `insert_intent` solo incluye `source_event_id` cuando se le pasa un valor (y silencia su salida).
- `payments_m1_schema_test.sh`: el rechazo de modo desconocido se prueba de dos formas: (1) la fila MIXED se rechaza (`violates check constraint`), (2) `ck_deposit_policies_mode` por si solo, quitando `ck_deposit_policies_amount` dentro de una transaccion que nunca se confirma (el error aborta el SQL y la conexion se cierra sin COMMIT), mas una asercion de que el CHECK de monto sigue existiendo.
- `payments_m_casos_schema_test.sh`: aplica M3 (`V20261209_2200__payments_pey_webhook_inbox.sql`) en los tres escenarios (orden cronologico real: M2, M3, M-unknown, M-casos); cabecera con prerrequisitos y sin la nota obsoleta «NO se ha ejecutado».
- `automation_m5_schema_test.sh`: aplica V68 (crea `agent_pending_actions`) con un stub de `automation.clinic_channel_settings` (tabla previa que V68 altera); cabecera con prerrequisitos.
- Defecto adicional de los tres scripts multi-base (m_unknown, m1, m_casos): `new_db` se invocaba como `$(new_db a)`, un subshell, de modo que el arreglo `dbs` del padre nunca se llenaba y el `trap cleanup` no borraba nada: cada corrida, incluso exitosa, dejaba 3-4 bases temporales. Ahora `new_db` fija `NEW_DB` en el shell actual (`new_db a; db_a=$NEW_DB`). Se borraron las bases residuales de corridas anteriores (solo las de prefijo `m1_test_`, `m_casos_test_`, `m_unknown_test_`). Tras las corridas finales, la lista de bases es la inicial (`medicloud postgres template0 template1`); no se tocaron otras bases ni contenedores.

## Aserciones negativas (los scripts fallan de verdad)

Se hizo una copia del arbol (`tools/` y `db/migration/`) en el scratchpad, se rompio una migracion de la copia y se corrio el script de la copia (el original no se toco; copia borrada):

| Script | Mutacion de la copia | Resultado |
|---|---|---|
| payments_m_unknown | indice unico `ux_payment_intents_source_event` -> no unico | exit 1: «el mismo source_event_id no crea dos intents (se esperaba rechazo y se acepto)» |
| payments_m1 | `PERCENT BETWEEN 1 AND 10000` -> `AND 20000` | exit 1: «PERCENT con mas de 10000 puntos base se rechaza» |
| payments_m1 | `ck_deposit_policies_mode` -> `CHECK (true)` | exit 1: «el CHECK de modo rechaza un modo desconocido aunque no exista el de monto» |
| payments_m_casos | `payment_refunds.amount_cents > 0` -> `>= 0` | exit 1: «un reembolso de 0 centavos se rechaza» |
| payments_m_casos | indice unico `ux_payment_transactions_primary_intent` -> no unico | exit 1: «un intent no admite dos PRIMARY» |
| automation_m5 | `deposit_cents > 0` -> `>= 0` | exit 3: «Se esperaba rechazo de deposit_cents = 0» |
| payments_m2 | `ck_payment_intents_amount` `> 0` -> `>= 0` | exit 3: «Se esperaba rechazo de amount_cents = 0» |
| cash_pey_source | `ux_cash_tickets_pey_source_ref` unico -> no unico | exit 3: «duplicate PEY source_ref accepted» |

## Defectos reales de migracion

Ninguno que obligue a editarlas. Observacion menor (no es un defecto): en `V20261212_1110__payments_accounts_deposit_policy.sql`, `ck_deposit_policies_mode` es redundante con `ck_deposit_policies_amount` (que tambien rechaza modos desconocidos); no se cambia.

## No verificado

- `payments_m2` y `cash_pey_source` no se modificaron; solo se corrieron (dos veces) y se les hizo la prueba negativa.
- No se ejecuto la bateria Java (Testcontainers) ni `check_migrations.py`: fuera del alcance (solo se tocaron `.sh`).
