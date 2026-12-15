# Clinerya

Clinerya es una aplicación web para administrar la operación diaria de clínicas y consultorios.
Reúne en un mismo sistema la atención clínica, la coordinación de citas y pacientes, y las tareas
administrativas y financieras de la clínica.

## Función

La aplicación permite que clínicas y sus equipos organicen su trabajo desde una plataforma común:
registran pacientes y personal, programan citas, mantienen el expediente clínico y gestionan los
procesos relacionados con tratamientos, cobros e inventario. Los permisos se asignan según el
usuario, su clínica y su función dentro del equipo.

## Objetivo

El objetivo de Clinerya es dar continuidad al flujo de trabajo de una clínica, desde la organización
de la atención hasta su seguimiento administrativo. Centraliza la información y las operaciones que
de otro modo quedarían repartidas entre herramientas distintas, y conserva controles de acceso y
registro de actividad para las operaciones sensibles.

## Alcance funcional

El sistema incluye módulos para:

- administrar cuentas, clínicas, consultorios, personal y permisos;
- registrar pacientes y gestionar citas, horarios, salas y listas de espera;
- documentar historias, notas clínicas, signos vitales, recetas, consentimientos y accesos al
  expediente;
- organizar tratamientos, cotizaciones, materiales e inventario;
- operar caja, pagos, facturación y contabilidad;
- conectar servicios externos para tareas como pagos, calendario, notificaciones y mensajería;
- automatizar procesos operativos configurados y revisar eventos de riesgo relacionados con pagos.

El alcance se centra en la gestión clínica y administrativa. El sistema ayuda a documentar y organizar
la atención; las decisiones de diagnóstico y tratamiento corresponden al profesional de salud.
Funciones e integraciones disponibles pueden variar según la configuración y el estado de cada
módulo.

## Arquitectura

Backend Spring Boot 3.5 / Java 21 (multimódulo Maven) y frontend React 19 + Vite. Cada módulo de
negocio se divide en `-domain` (reglas, casos de uso y puertos, sin framework) e `-infra` (adaptadores
web, persistencia y comunicación entre módulos).

## Despliegue

Los requisitos, las variables y la lista de comprobación están en [docs/despliegue.md](docs/despliegue.md).

## Pruebas

### Cómo ejecutarlas

```bash
# Backend completo (genera el reporte JaCoCo por módulo)
mvn -B verify

# Un solo módulo (y los módulos de los que depende)
mvn -B -pl clinerya-cash/clinerya-cash-domain -am test

# Una sola clase de test
mvn -B -pl clinerya-cash/clinerya-cash-domain -am test -Dtest=TicketServiceTest -Dsurefire.failIfNoSpecifiedTests=false
```

El reporte de cobertura de cada módulo queda en `<módulo>/target/site/jacoco/index.html`
(el CSV, en `jacoco.csv` de la misma carpeta). El CI lo sube como artefacto `jacoco-coverage-report`.

> Frontend: las pruebas y el build se ejecutan en CI con `npm run test:coverage` y `npm run build`
> desde `clinerya-frontend`.

### Convenciones

- **Nombre:** `<Clase>Test`. Las reglas de permisos van en `<Clase>AuthorizationTest`.
- **Ubicación:** `src/test/java` del mismo módulo, en el mismo paquete que la clase probada.
- **Dominio (`*-domain`):** JUnit 5 + Mockito (`spring-boot-starter-test`), sin Spring. Los puertos de
  salida se mockean; las reglas de negocio se prueban a través del caso de uso.
- **Modelo:** las reglas que viven en las entidades (por ejemplo `User`, `Ticket`) se prueban directo,
  sin mocks.
- **Cada servicio cubre como mínimo:** camino feliz, validaciones de entrada, entidad no encontrada,
  autorización (usuario sin sesión y sin permiso), eventos de dominio publicados y casos límite.
- **Arquitectura:** `clinerya-app` valida con ArchUnit que los endpoints exijan permisos.
- **Desarrollo guiado por tests:** primero el test en rojo, luego el código que lo pone en verde.

### Qué cubre cada módulo

| Módulo | Qué se prueba | Estado |
|---|---|---|
| `clinerya-core` | Eventos de dominio, puertos de seguridad, utilidades compartidas | Pendiente |
| `clinerya-users` | Registro, verificación de correo, código de verificación, reenvío, restablecer contraseña, perfil, bloqueo por intentos fallidos | **Cubierto** (dominio) |
| `clinerya-auth` | Login, logout, refresco y validación de token, lista negra, límite de intentos | Parcial |
| `clinerya-staff` | Alta e incorporación, operaciones de personal, compensación | Parcial (dominio ~83 %) |
| `clinerya-clinics` | Alta, onboarding, consultorios, especialidades | Parcial: `OnboardClinicService` cubierto; `ManageClinicService` y `ClinicRoomService` con poca cobertura |
| `clinerya-patients` | Alta y edición de pacientes, validación de datos | Pendiente |
| `clinerya-records` | Notas clínicas, recetas, historia médica, consentimientos, bitácora de accesos, expediente compartido, CIE-10, cifrado AES | Parcial |
| `clinerya-attachments` | Subida y reglas de adjuntos | Parcial |
| `clinerya-inventory` | Materiales, movimientos de stock, compras, reservas | Parcial |
| `clinerya-treatments` | Catálogo, cotizaciones, visitas | Parcial |
| `clinerya-agenda` | Citas, bloqueos de sala, lista de espera, horarios, reservas de material | Parcial |
| `clinerya-integrations` | Conexión OAuth con Google, preferencias, revisión de eventos externos; sincronización, refresco de credenciales y vinculación de eventos | Parcial: dominio cubierto, `infra` pendiente |
| `clinerya-cash` | Sesiones de caja, gastos, tickets (cobros, descuentos, cotizaciones, anulación), cobros pendientes | Parcial, `TicketService` cubierto |
| `clinerya-accounting` | Asientos, estado de resultados, saldos iniciales | Parcial (dominio ~73 %) |
| `clinerya-notifications` | Creación y lectura de notificaciones | Cubierto (dominio) |
| `clinerya-collaboration` | Invitar, aceptar, rechazar y revocar acceso externo; verificación de acceso | **Cubierto** (dominio) |
| `clinerya-messaging` | Publicación y entrega de eventos | Pendiente |
| `clinerya-app` | Pruebas de arquitectura (ArchUnit) | Parcial |
| `clinerya-frontend` | Lógica pura por módulo y componentes críticos (Auth, Caja, Agenda) | Pendiente |

### Cobertura

Línea base medida con `mvn test` sobre `main` (solo aparecen los módulos que ya tenían tests):

| Módulo | Líneas | Ramas |
|---|---|---|
| accounting-domain | 72,5 % | 48,5 % |
| agenda-domain | 40,9 % | 26,6 % |
| attachments | 38,3 % | 56,7 % |
| auth-domain | 93,0 % | 73,7 % |
| auth-infra | 43,3 % | 38,7 % |
| cash-domain | 54,9 % | 36,7 % |
| clinics-domain | 14,8 % | 12,0 % |
| inventory-domain | 41,4 % | 25,6 % |
| inventory-infra | 0,0 % | 0,0 % |
| notifications-domain | 96,8 % | 65,8 % |
| records-infra | 9,9 % | 21,8 % |
| staff-domain | 83,2 % | 55,6 % |
| treatments-domain | 67,0 % | 48,4 % |
| app | 0,0 % | 0,0 % |

Tests de la línea base: 231 casos, todos en verde.

Mejoras ya aplicadas sobre esa base (suite actual: 559 tests, 0 fallos y 0 omitidos):

| Módulo | Antes | Ahora (líneas) |
|---|---|---|
| `cash-domain` (`TicketService`: 9 % → 100 %) | 54,9 % | 91,4 % |
| `users-domain` | sin tests | 98,5 % |
| `collaboration-domain` | sin tests | 99,0 % |
| `integrations-domain` | sin tests | 97,0 % |
| `agenda-domain` (`AppointmentService`: 40 % → 99 %) | 40,9 % | 89,8 % |
| `clinics-domain` (`ManageClinicService`: 13 % → 100 %, `ClinicRoomService`: 29 % → 99 %) | 14,8 % | 96,7 % |
| `inventory-domain` (`InventoryMovementService`: 28 % → 99 %) | 41,4 % | 64,5 % |

> Limitación de la medición: JaCoCo reporta por módulo solo las clases del módulo donde corren
> los tests. Los tests de `records` viven en `clinerya-records-infra`, así que su cobertura de
> `records-domain` no aparece todavía (se resuelve con `report-aggregate`, Fase 0 pendiente).

**Meta:** 80 % de líneas en cada `*-domain` y 60 % en cada `*-infra`. Aún no hay umbral que
falle el build; se añadirá de forma progresiva (empezando por lo medido y subiendo) al final del plan.

### Estado

Plan de ampliación por fases (cada una en su propio PR):

1. Base de medición (hecha).
2. Servicios de dominio sin test o con poca cobertura (hecha, salvo `PatientService`, que espera a
   `feat/automatizacion-agentica`, y los servicios de `integrations-infra`).
3. Profundizar servicios con ramas sin probar: `ManageClinicService`, `ClinicRoomService`,
   `InventoryMovementService` y `AppointmentService` hechos; quedan `OpeningBalanceService`,
   `StaffOperationsService`, `JournalEntryService`, `PurchasingService`, `TemporaryRecordShareService`,
   `QuotationService` y `MaterialService`.
4. Modelo de dominio y `clinerya-core`.
5. Capa infra, solo unitaria: mappers, controladores con `@WebMvcTest`, adaptadores entre módulos.
6. Frontend con Vitest.
7. CI: correr en ramas de feature y PRs, job de `npm test` y umbral de cobertura.
