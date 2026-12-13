# CLINYA-2 · Pey por clínica · Resumen de ejecución

Rama de integración `CLINYA-2-pc` (sobre `CLINYA-2-impl`). Nada está publicado (sin push ni PR).

| Fase | Commit | Quién | Verificado por el supervisor |
|---|---|---|---|
| F0 contratos | `16a26e2` | supervisor | RED→GREEN dominio, arquitectura |
| F1 almacén cifrado | `2e85f01` | agente A | payments-domain/infra con ITs reales, scripts de esquema |
| F2 emisión/consulta por clínica | `44235b5` | agente A | 398 + 206 pruebas, arquitectura |
| F3 webhook por clínica | `4b9ac5d` + `e71f6d1` | agente A + supervisor | ITs, Auth pública, clave fuera de logs, bandeja aislada por clínica |
| F4 servicio y API de ajustes | `98f20a1` | agente B + corrección del supervisor | borrar el secreto desactiva la cuenta (RED observado) |
| F5 tarjeta en Ajustes | `3c24c0c` | agente C | 99 archivos / 496 pruebas, `tsc -b` limpio (contenedor con dependencias) |
| F6 E2E estricto de dos clínicas | `510b8cf` + `7dcaa23` | agente C + supervisor | 182 PASS / 0 FAIL / 0 HUECOS contra el stack real |

## Hallazgos de la revisión

- Un aviso de la clínica A sobre un intent de B quedaba como fila `FAILED` y aplazaba para siempre el cierre del intent de B
  (`JdbcPaymentJobsStore.hasUnresolvedInbox`). Corregido: solo cuentan filas sin clínica o de la clínica del intent.
- `MANAGE_INTEGRATIONS` depende del plan (PRO+): una clínica recién registrada no puede configurar Pey hasta tener plan.
- El identificador de cuenta de Pey (`pey_account_ref`) es único en toda la plataforma.
- La caché de plan (TTL corto) retrasa unos segundos el permiso tras cambiar el plan.

## Pendiente (no cubierto)

- Llamadas reales a Pey (solo producción) y WhatsApp/Meta: no se probaron. Un cobro real de prueba exige confirmación expresa.
- Retirar la ruta global sin clave (`/webhook`) en producción: hoy solo responde si existe el secreto de entorno.
- Rotar la URL del webhook deja a Pey apuntando a la anterior hasta que se actualice en su portal.
