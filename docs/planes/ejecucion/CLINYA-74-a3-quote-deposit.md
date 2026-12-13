# CLINYA-74 · A3 · `quoteDeposit` en el chatbot — informe de ejecución

Agente: Claude W2-C3. Rama: `CLINYA-74-a3-quote-deposit`. Plan: CLINYA-2 v4.19, ola 2.

## 1. Tareas completadas y commits

| Parte | Commit | Contenido |
|---|---|---|
| 1 Adaptador real de `DepositDecisionPort` | `cf0626e` | Contrato público en `clinerya-core` (`DepositQuotePort`, `DepositQuoteResult`), implementación en Payments (`ClinicDepositQuote`, bean solo con los límites externos configurados), adaptador `QuotedDepositDecisionAdapter` + `AutomationDepositConfig` en Automation, regla ArchUnit nueva. |
| 2 Chatbot sin montos del LLM | (este commit) | Regla `DEPOSIT_RULE` en `AgentInstructions`, pruebas de aislamiento (`ChatbotDepositIsolationTest`, `ConversationAgentTest`, `MoneyLabelTest`). |

## 2. Diseño (parte 1)

- **Mecanismo entre módulos.** El repo ya usa puertos de `clinerya-core` implementados por el módulo dueño (p. ej. `ClinicPlanEntitlementPort`, `NotificationPublisherPort`). Se creó `com.jclinical.core.payments.DepositQuotePort.quote(clinicId, serviceTotalCents) -> DepositQuoteResult(outcome, amountCents)` con `Outcome {NOT_REQUIRED, REQUIRED, EXCEEDS_LIMIT, NOT_CONFIGURED}`. El monto solo existe con `REQUIRED`.
- **Payments.** `ClinicDepositQuote` (dominio, sin Spring) envuelve `DepositPolicyService.quoteDeposit`: `EXCEEDS_CODI_LIMIT -> EXCEEDS_LIMIT`; `PeyAccountNotConfiguredException`/`QrTtlOutOfRangeException -> NOT_CONFIGURED`; cualquier otro fallo se propaga (no se interpreta como «sin anticipo», para no agendar gratis por un error de base). El bean `DepositQuotePort` lleva el mismo `@ConditionalOnProperty` que `DepositPolicyService`.
- **Automation.** `QuotedDepositDecisionAdapter` (infra): total del servicio = precio fijo del catálogo (`TreatmentCatalogAdapter`, solo `fixedPrice` y precio > 0) convertido a centavos con `HALF_UP`; el `depositCents` que ya traiga la solicitud no influye. `EXCEEDS_LIMIT`/`NOT_CONFIGURED` = sin anticipo + aviso a revisión (`NotificationPublisherPort`, módulo `AUTOMATION`, `sourceKey = DEPOSIT_REVIEW_<requestId>` idempotente, sin PII ni montos; su fallo no cambia la decisión). Total desconocido (sin `serviceId`, servicio fuera del catálogo o sin precio fijo) = sin anticipo, sin cotizar.
- **Wiring.** Un único bean `automationDepositDecision` en `AutomationDepositConfig` (sin `@Primary`): si hay `DepositQuotePort` en el contexto usa el adaptador real; si no (límites de Payments sin configurar, fail-closed) conserva `NoDepositDecisionAdapter` y lo registra en INFO. Se retiró el bean de `AutomationConfig`.
- **ArchUnit.** `PaymentsIsolationArchTest` ahora exige que Automation no dependa de NINGUNA clase de `com.jclinical.payments..` (más fixture de violación `AutomationQuotingThroughPaymentsInternals`). Pasa `AutomationIsolationArchTest` y el resto.
- **Parte 2.** El chatbot ya mostraba el anticipo desde el evento `request.resolved(PAYMENT_REQUIRED)` (`MoneyLabel.mxn(event.depositCents())`, centavos formateados solo al renderizar) y la ruta `ESPERANDO_PAGO` sin LLM; `replacesAppointmentId != null` ya devolvía sin anticipo (A1). Se fijó con pruebas y se añadió `AgentInstructions.DEPOSIT_RULE` (el modelo no menciona, calcula, negocia ni acepta montos de anticipo). `GroundingGuard` ya rechaza un precio que solo dijo el paciente (prueba nueva).

## 3. Pruebas

Comandos (JDK 21, `MAVEN_OPTS=-Xmx768m`, `-o`):

```
mvn -o test -pl clinerya-payments/clinerya-payments-domain -am -Dtest='DepositQuoteResultTest,ClinicDepositQuoteTest' -Dsurefire.failIfNoSpecifiedTests=false
mvn -o test -pl clinerya-payments/clinerya-payments-infra -am -Dtest=DepositPolicyConfigTest -Dsurefire.failIfNoSpecifiedTests=false
mvn -o test -pl clinerya-automation/clinerya-automation-infra -am
mvn -o test -pl clinerya-automation/clinerya-automation-infra,clinerya-app -am -Dtest='*Test,*ArchTest' -Dsurefire.failIfNoSpecifiedTests=false   # BUILD SUCCESS
```

Totales por módulo (sumando `surefire-reports`, 0 fallos, 0 errores, 0 omitidas): core 42, automation-domain 379, automation-infra 118, payments-domain 116, payments-infra 36, app 50.

RED → GREEN:
- Parte 1: RED de compilación `cannot find symbol: DepositQuoteResult / ClinicDepositQuote / QuotedDepositDecisionAdapter / AutomationDepositConfig`; `DepositPolicyConfigTest` RED en runtime (`NoSuchBeanDefinition DepositQuotePort`, 1 error de 5). GREEN: core 4, payments-domain 8 nuevas, payments-infra 5, automation-infra 18 en los tres archivos tocados, app 13 (ArchTests + `DepositQuoteWiringTest`).
- Parte 2: RED de compilación `cannot find symbol DEPOSIT_RULE` (`AgentInstructionsTest`). GREEN: automation-domain 379 (todas). `ChatbotDepositIsolationTest`, la prueba de `ConversationAgentTest` y `MoneyLabelTest` son de caracterización: describen comportamiento ya existente (A1/GroundingGuard) y pasaron en verde desde el primer intento; no tienen RED, y así se declara. Una versión inicial de `noToolOf...` falló por mi propia regex (demasiado amplia: `servicios_y_precios`, `dias`); se corrigió la prueba, no el código.

Cobertura: no hay jacoco. Estimación por inspección: toda rama nueva (cada `Outcome`, total desconocido por 4 vías, redondeo, fallo del aviso, fallo inesperado propagado, con/sin `DepositQuotePort`, sin/ con notificaciones) tiene al menos una prueba; > 85 % de líneas nuevas.

## 4. No se pudo ejecutar / verificar

- Nada con Docker/PostgreSQL (no hay): no se tocó ninguna migración ni consulta SQL; `check_migrations.py` no aplica.
- No se arrancó la aplicación completa de Spring con base de datos. El cableado entre módulos se probó con `ApplicationContextRunner` (`DepositQuoteWiringTest`, `AutomationDepositConfigTest`, `DepositPolicyConfigTest`) usando puertos en memoria y `JdbcTemplate` simulado; no hay prueba contra la política real en base.
- No se corrió ningún cobro ni llamada a Pey.

## 5. Contratos para otros agentes

- `com.jclinical.core.payments.DepositQuotePort#quote(UUID clinicId, long serviceTotalCents): DepositQuoteResult`.
- `DepositQuoteResult(Outcome outcome, long amountCents)`; fábricas `notRequired()`, `required(long)`, `exceedsLimit()`, `notConfigured()`; `requiresDeposit()`, `needsReview()`.
- Bean `depositQuotePort` (Payments) existe solo con `app.payments.codi.max-charge-cents` y `app.payments.pey.max-qr-ttl-seconds` configuradas. Sin ellas Automation no exige anticipo.
- Bean `automationDepositDecision` ahora vive en `AutomationDepositConfig` (antes en `AutomationConfig`); `AutomationConfig.automationDepositDecision()` ya no existe.
- Aviso de revisión: `NotificationCommand(clinicId, "AUTOMATION", "DEPOSIT_REVIEW_<requestId>", "WARNING", ...)`, `actionPath = null`.
- A4/A5 no cambian: siguen consumiendo `request.resolved(PAYMENT_REQUIRED)` con `depositCents`.

## 6. Archivos fuera de alcance

Ninguno fuera de `clinerya-core`, `clinerya-payments`, `clinerya-automation` y las pruebas ArchUnit/wiring de `clinerya-app` (solo `src/test`). No se tocó ninguna migración ni el `pom.xml`.

## 7. Discrepancias y dudas para el orquestador

1. **I1 vs catálogo en pesos.** El catálogo publica `BigDecimal` en pesos y `quoteDeposit` pide centavos; la conversión pesos→centavos (única, `HALF_UP`) ocurre en `QuotedDepositDecisionAdapter`, fuera de `PeyClient`/Cash, que I1 nombra como únicos puntos de conversión. Se eligió así porque el dominio de Payments no puede depender de Tratamientos. Decidir si se acepta o si el catálogo debe exponer centavos.
2. **Servicio sin precio fijo o sin `serviceId` = sin anticipo.** `quoteDeposit` necesita un total y una política `PERCENT` no es calculable sin él; con `FIXED` se podría cobrar, pero hoy `min(fijo, total)` exige total. Se eligió no inventar monto. Consecuencia: una clínica con política activa que ofrezca servicios «varía por paciente» agenda sin anticipo y sin aviso (cotizar a ciegas generaría avisos para toda clínica sin política). Si el Líder quiere cobrar en ese caso hace falta decidir una regla (p. ej. anticipo fijo sin tope) y tocar `DepositPolicyService`, que es de Payments.
3. **«Aviso a revisión» (§10)** no tiene un mecanismo definido en el plan: se usó la notificación de la clínica (`NotificationPublisherPort`) por ser lo existente; no abre un caso formal de B11.
4. **La cotización ocurre dentro de la transacción de `accept`/`choose`** (el puerto lo exige) y lee política y cuenta de Payments por JDBC; el aviso se escribe en la misma transacción, así que un rollback lo descarta (aceptable: la solicitud no avanzó).
5. **Reprogramaciones:** sin cambios; siguen sin anticipo por la regla de A1 (no se consulta el puerto), cubierto por prueba nueva.
6. `GroundingGuard` acepta como respaldo cualquier cifra de un resultado de herramienta o de un mensaje previo del asistente (incluido el mensaje `PAYMENT_REQUIRED` del sistema): el LLM podría repetir ese monto correcto, pero no uno distinto. Es lo deseado.
