# Migraciones del módulo de autenticación (`auth`)

Registro de migraciones aditivas del módulo de autenticación.

## `V20261211_1100__auth_refresh_token_families` (CLINYA-92, punto 3)

**Objetivo:** conservar las revocaciones de familias de refresh tokens. Al detectar reuso fuera de la ventana de gracia de 10 segundos o al cerrar sesión, se revoca la familia completa hasta que venza su vida útil.

### Objetos

| Objeto | Para qué |
|---|---|
| `core.revoked_refresh_families` | Guarda el UUID de cada familia revocada, su vencimiento y la hora de revocación. `family_id` es la clave primaria para que la revocación sea idempotente. |
| `idx_revoked_refresh_families_expires_at` | Índice que usa el purgado horario para eliminar familias vencidas. |

### Reversión

```sql
DROP TABLE core.revoked_refresh_families;
```

No hay pérdida de datos relevante: la tabla solo conserva revocaciones que dejan de ser necesarias cuando vence la vida útil de los refresh tokens de la familia.

### Evidencia

Se ejecutó `python3 tools/migrations/check_migrations.py --help` y el comando `--base-ref origin/integraciones-y-pruebas`. La CLI compara `base...HEAD`, por lo que no cuenta archivos que siguen sin rastrear en el worktree; se aplicó además la función `check_migrations` con esta migración como archivo nuevo frente a la lista de la rama base: `Migraciones OK (82 archivos, 1 nuevos)`. No se aplicó contra PostgreSQL; la verificación de base de datos queda para la prueba de integración del responsable del entorno.

Verificación contra PostgreSQL 16 real (contenedor aislado, backend de la rama): Flyway aplicó `20261211.1100 auth refresh token families` con `success = true` y el backend arrancó. Con el backend corriendo se probó por HTTP: login con `jti` y `fam`; rotación con cookie nueva y misma familia; reuso dentro de 10 s (access nuevo, sin `Set-Cookie`); reuso tras 11 s (401 y familia revocada, incluido el refresh vigente); 6 refrescos simultáneos del mismo token (1 rota, 5 en gracia); logout seguido de reuso inmediato (401); y cookie ausente o inválida (401).
