# Informe W2-L2 — IT-12a DST y frontera de caducidad

## Resultado

Se añadieron pruebas de dominio para `HoldTime`/`OnlineBookingService`: caducidad del hold en el retroceso y avance DST, comparación usando zonas distintas en `Clock`, rechazo de renovación en `expires_at == now` y `now - 1 s`, rechazo sin mutación/reintento, renovación vigente, idempotencia, no acortamiento y conversión ambigua/no ambigua. No se cambió código de producción ni esquema.

## Pruebas

Comando ejecutado:

```sh
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m
mvn -o test -pl clinerya-agenda/clinerya-agenda-domain -am -Dtest='HoldTimeTest,OnlineBookingServiceDstTest' -Dsurefire.failIfNoSpecifiedTests=false
```

Resultado real: 11 pruebas, 1 fallo, 0 errores, 0 omitidas. `HoldTimeTest`: 6/6 verdes. `OnlineBookingServiceDstTest`: 4/5 verdes; primavera, zonas, frontera/idempotencia y no acortamiento pasaron. ROJO esperado confirmado en otoño:

```text
fallBackHoldExpiresAfterTenRealMinutes: the hold must be inactive at ten elapsed minutes
expected: <false> but was: <true>
Tests run: 11, Failures: 1, Errors: 0, Skipped: 0
```

Primera ejecución de `OnlineBookingServiceTest` existente no pudo iniciar Mockito (17 errores por autoadjuntar Byte Buddy a la JVM en este entorno); por eso se aisló la prueba nueva en un test sin Mockito. La segunda ejecución aislada anterior midió el mismo defecto: el esperado `2026-11-01T06:05:00Z` salió como `2026-11-01T07:05:00Z`.

## Hallazgo y autorización

`holdSlot` crea la expiración sumando el TTL en `LocalDateTime`. En New York, desde 01:55 EDT, diez minutos reales después el reloj civil vuelve a 01:05 EST; `isActiveAt` todavía compara esa hora como menor que la expiración civil 02:05. El apartado sigue activo y caduca 70 minutos después del instante de creación.

I11 del plan exige migrar `expires_at` a `TIMESTAMPTZ` si falla cualquier aserción DST, bajo autorización 1.3 adicional. Esta ejecución solo autorizó W2-L2, por lo que la migración y cambios de infraestructura quedan pendientes de esa autorización. No se declara IT-12a verde; no hay commit porque la suite de alcance conserva el fallo observado.

## Contratos y alcance

- Contratos observados: `HoldTime(ZoneId)`, `HoldTime.of(Clock)`, `toCivil(Instant)`, `toInstant(LocalDateTime)`; `OnlineBookingService.renewHold(UUID clinicId, UUID holdId, Instant requestedExpiresAt)` y `expiryOf(SlotHold)`.
- Columnas/eventos nuevos: ninguno.
- Archivos fuera del alcance tocados: ninguno. Sin migraciones, Payments, servicios externos ni cobros.
- Hash de commit: ninguno; cambios pendientes sin commit por el fallo DST y la autorización de migración requerida.
