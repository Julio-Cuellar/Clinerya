package com.jclinical.app.architecture;

import com.jclinical.automation.archfixture.AutomationHoldingPeyKey;
import com.jclinical.automation.archfixture.AutomationQuotingThroughPaymentsInternals;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * CLINYA-55 (B1). La llave de Pey de cada clínica vive solo en el módulo de pagos. La automatización
 * (chatbot) pide cobros por los puertos de entrada de pagos y escucha sus eventos, pero nunca toca
 * la llave ni los adaptadores que la leen. Si el agente se equivoca o se filtra su contexto, no hay
 * secreto que filtrar.
 */
class PaymentsIsolationArchTest {

    private static final JavaClasses CLASSES = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.jclinical");

    /** Nadie fuera de pagos depende del tipo que guarda la llave. */
    static final ArchRule ONLY_PAYMENTS_SEES_THE_PEY_KEY = noClasses()
            .that().resideOutsideOfPackage("com.jclinical.payments..")
            .should().dependOnClassesThat().resideInAPackage("com.jclinical.payments.domain.secret..")
            .because("la llave de Pey es un secreto del modulo de pagos; la automatizacion nunca la ve");

    /** La automatización tampoco entra a los adaptadores de pagos (cliente de Pey, persistencia). */
    static final ArchRule AUTOMATION_NEVER_REACHES_PAYMENTS_INFRA = noClasses()
            .that().resideInAPackage("com.jclinical.automation..")
            .should().dependOnClassesThat().resideInAPackage("com.jclinical.payments.infra..")
            .because("la automatizacion solo usa los puertos de entrada y los eventos de pagos");

    /**
     * A3 (CLINYA-74): la automatización cotiza el anticipo solo por el contrato público de core
     * ({@code com.jclinical.core.payments}); no conoce ninguna clase de Payments.
     */
    static final ArchRule AUTOMATION_QUOTES_ONLY_THROUGH_THE_CORE_CONTRACT = noClasses()
            .that().resideInAPackage("com.jclinical.automation..")
            .should().dependOnClassesThat().resideInAPackage("com.jclinical.payments..")
            .because("el anticipo se cotiza por el puerto publico de core, no por clases internas de Payments (1.5/1.6)");

    @Test
    void theAutomationQuotesDepositsOnlyThroughTheCoreContract() {
        AUTOMATION_QUOTES_ONLY_THROUGH_THE_CORE_CONTRACT.check(CLASSES);
    }

    @Test
    void theContractRuleCatchesAnAutomationClassUsingPaymentsInternals() {
        JavaClasses violation = new ClassFileImporter().importClasses(AutomationQuotingThroughPaymentsInternals.class);

        assertThrows(AssertionError.class, () -> AUTOMATION_QUOTES_ONLY_THROUGH_THE_CORE_CONTRACT.check(violation));
    }

    @Test
    void onlyThePaymentsModuleSeesThePeyKey() {
        ONLY_PAYMENTS_SEES_THE_PEY_KEY.check(CLASSES);
    }

    @Test
    void theAutomationNeverReachesThePaymentsAdapters() {
        AUTOMATION_NEVER_REACHES_PAYMENTS_INFRA.check(CLASSES);
    }

    @Test
    void theRuleCatchesAnAutomationClassHoldingThePeyKey() {
        JavaClasses violation = new ClassFileImporter().importClasses(AutomationHoldingPeyKey.class);

        assertThrows(AssertionError.class, () -> ONLY_PAYMENTS_SEES_THE_PEY_KEY.check(violation));
    }

    @Test
    void thePaymentsDomainOnlyKnowsTheSharedCore() {
        noClasses().that().resideInAPackage("com.jclinical.payments.domain..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "com.jclinical.agenda..", "com.jclinical.automation..", "com.jclinical.cash..",
                        "com.jclinical.accounting..", "com.jclinical.patients..", "com.jclinical.clinics..",
                        "com.jclinical.billing..", "org.springframework..", "jakarta.persistence..")
                .because("el dominio de pagos habla con el resto solo por sus puertos")
                .check(CLASSES);
    }
}
