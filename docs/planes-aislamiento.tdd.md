# Evidencia TDD: aislamiento por plan (CLINYA-24 a CLINYA-28)

Fuente: plan de planes Plus/Pro/Max (sin Stripe). Stripe, registro con pago, Accounting/Notifications y validación final con sandbox quedan en CLINYA-29, 30 y 31 (Por hacer).

| Etapa | Jira | Commit | Qué se garantiza | Pruebas |
|---|---|---|---|---|
| 0 | CLINYA-24 | f5bb23d | Catálogo Plus/Pro/Max acumulativo; cada permiso clasificado; reportes avanzados separados | ClinicPlanCatalogTest, PlanSnapshotTest, IncomeStatementServiceTest, ClinicStaffServiceTest |
| 1 | CLINYA-25 | 612d92e | Plan por clínica (migraciones V76/V77), caché con TTL, auditoría de cambios | módulos billing-domain/infra, DevDataSeederTest |
| 2 | CLINYA-26 | 6acd12c | Permiso efectivo = plan ∩ rol/overrides; conceder fuera del plan → 409 PLAN_FEATURE_NOT_INCLUDED; sin plan → nada habilitado | ClinicStaffServiceTest, StaffInfrastructureAdaptersTest |
| 3 | CLINYA-27 | 589de1f | Límites de usuarios, consultorios y almacenamiento → 409 PLAN_LIMIT_EXCEEDED; el titular no ocupa lugar | PlanLimitGuardTest, ClinicRoomServiceTest, AttachmentServiceTest, UserControllerTest, ClinicOwnerAdapterTest |
| 4 | CLINYA-28 | 05574a1 | Endpoints de plan/consumo/catálogo público con rate limit; asignación manual tras flag; UI de plan | PlanControllersTest (9), ClinicPlanUsageAdapterTest (2), RateLimitingFilterTest (8), planQuota.test.ts (9), api.test.ts |

Cada etapa se hizo en RED→GREEN (RED: test que falla antes de implementar). Validación: `mvn -B -o install` del reactor completo en verde (incluye PermissionEnforcementArchTest y los umbrales de cobertura configurados); frontend `vitest run` 58 pruebas en verde.

## Huecos conocidos
- Migraciones V76/V77 y la consulta nativa con `pg_advisory_xact_lock` no se probaron contra PostgreSQL real.
- `tsc -b` falla solo en tests ajenos por falta de `@testing-library` en `node_modules` (previo a estos cambios).
- `MANAGE_CLINIC_BACKUPS` quedó clasificado en Max (no estaba en la matriz): confirmar.
- Una clínica sin plan no tiene permisos operativos hasta asignarle uno (asignación manual tras `app.billing.manual-assignment-enabled=true`).
