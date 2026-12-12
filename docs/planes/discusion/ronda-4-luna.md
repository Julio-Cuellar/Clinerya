# Discusión ronda 4 (Luna 6)

## A. Verificación de incorporación

| id | estado | razón / texto exacto si no cierra |
|---|---|---|
| N-03 | ABIERTO | La tabla exige evidencia de que no hubo liquidación y que el QR ya no es cobrable, pero la definición general de `CLOSED` aún permite cerrarlo porque «su caso se resolvió». Como `CLOSED` libera el índice de intent vivo, queda una contradicción que afecta los reintentos. Para cerrar: «`CLOSED` es terminal y solo se permite cuando se documentó que el intento no liquidó y que el QR ya no es cobrable; resolver el caso comercial sin esa evidencia no basta». [Plan, §4, línea 90](</home/juls_d3v/Documentos/Clinerya/docs/planes/plan-clinya-2-v4.md:90>) [§4, líneas 103–105](</home/juls_d3v/Documentos/Clinerya/docs/planes/plan-clinya-2-v4.md:103>) [§5, línea 121](</home/juls_d3v/Documentos/Clinerya/docs/planes/plan-clinya-2-v4.md:121>) |
| N-10 | RESUELTO | E8 incorpora el handler transaccional, inbox, Agenda, solicitud y outbox en una sola TX; exige mismo DataSource y transaction manager, ACK tras commit y los dos casos de IT-12. A5 remite a E8. [Plan, §6, línea 141](</home/juls_d3v/Documentos/Clinerya/docs/plan-clinya-2-v4.md:141>) [§8, línea 194](</home/juls_d3v/Documentos/Clinerya/docs/plan-clinya-2-v4.md:194>) |
| N-12 | RESUELTO | E14 y B15 fijan `batch-size=1`, timeout de confirm correlacionado de 3 s y excepción ante timeout, nack o return; IT-12 comprueba que el outbox no se borra. [Plan, §6, línea 147](</home/juls_d3v/Documentos/Clinerya/docs/plan-clinya-2-v4.md:147>) [§8, línea 181](</home/juls_d3v/Documentos/Clinerya/docs/plan-clinya-2-v4.md:181>) |
| ALG-05 | PARCIAL | I11 incorpora fielmente la prueba DST y la migración condicional. Sin embargo, el plan ubica IT-12 en Fase 3, después de Gate 1; véase el hallazgo nuevo en C. Para cerrar: «Desdoblar IT-12: ejecutar su subprueba DST en Fase 0/1 y hacerla prerrequisito de Gate 1; completar el resto de IT-12 en Fase 3». [Plan, §2, línea 53](</home/juls_d3v/Documentos/Clinerya/docs/plan-clinya-2-v4.md:53>) [§8, línea 196](</home/juls_d3v/Documentos/Clinerya/docs/plan-clinya-2-v4.md:196>) |
| N-11 | RESUELTO | M-casos especifica backfill primario desde M2, reproceso de transacciones de M3 anteriores a B14, deduplicación con validación de conflictos y conciliación sin filas pendientes en Gate-P. [Plan, §5, línea 125](</home/juls_d3v/Documentos/Clinerya/docs/plan-clinya-2-v4.md:125>) |
| N-13 | PARCIAL | B16 enumera los campos, amplía M3, permite `raw_body` nullable y manda eventos no parseables a revisión. Falta decir expresamente que el procesamiento se hará desde esos campos normalizados. Añadir: «procesar desde esos campos normalizados». [Plan, §8, línea 197](</home/juls_d3v/Documentos/Clinerya/docs/plan-clinya-2-v4.md:197>) [Cierre propuesto en ronda 3](</home/juls_d3v/Documentos/Clinerya/docs/planes/discusion/ronda-3-luna.md:68>) |
| N-14 | RESUELTO | M-casos incluye identificador idempotente, transacción, monto, moneda, fecha, referencia, actor, resultado e historial; también limita la suma devuelta al cobro. [Plan, §5, línea 125](</home/juls_d3v/Documentos/Clinerya/docs/plan-clinya-2-v4.md:125>) |

## B. Contradicciones internas encontradas

- **`CLOSED` vs. transiciones e índice:** la excepción «o que su caso se resolvió» en la definición de estado contradice el requisito de evidencia en la transición `REVIEW_REQUIRED→CLOSED`. El índice parcial excluye `CLOSED`, así que esa ambigüedad puede habilitar un intent nuevo mientras el QR anterior aún sea cobrable.
- **I11 vs. calendario:** I11 exige IT-12 antes de Gate 1, pero la tarea IT-12 figura en Fase 3; Gate 1 es el smoke de Fase 1. [Plan, §8, línea 187](</home/juls_d3v/Documentos/Clinerya/docs/plan-clinya-2-v4.md:187>) [Compuertas, línea 201](</home/juls_d3v/Documentos/Clinerya/docs/plan-clinya-2-v4.md:201>)
- E8 y A5 son compatibles: A5 remite a las condiciones transaccionales de E8. B15 y E14 coinciden en límites y manejo de fallos. M-casos y Gate-P coinciden en la conciliación previa a habilitar pacientes reales.

## C. Hallazgos nuevos (solo CRÍTICA/ALTA)

**ALTA — La prueba DST bloqueante está programada después de Gate 1.** Si se sigue el calendario de §8, el smoke controlado puede ejecutarse antes de la prueba que I11 declara requisito previo. Hay que adelantar y separar la subprueba DST de IT-12, o posponer Gate 1 hasta que se complete.

## D. Riesgo residual aceptado

Riesgo residual aceptado: el MVP usa un relay único y difiere el lease y el despliegue multinstancia; reabrir esa decisión si se despliega más de un relay.

## G. Veredicto

VEREDICTO: DESACUERDO (3 abiertos: N-03, ALG-05, N-13)