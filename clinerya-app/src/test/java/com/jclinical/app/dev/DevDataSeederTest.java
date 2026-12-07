package com.jclinical.app.dev;

import com.jclinical.billing.domain.model.AssignPlanCommand;
import com.jclinical.billing.infra.config.TransactionalPlanAssigner;
import com.jclinical.clinics.domain.model.Clinic;
import com.jclinical.clinics.domain.ports.in.ManageClinicUseCase;
import com.jclinical.core.domain.ClinicSpecialty;
import com.jclinical.core.plan.ClinicPlanCode;
import com.jclinical.core.plan.PlanStatus;
import com.jclinical.inventory.domain.model.Material;
import com.jclinical.inventory.domain.ports.in.ManageInventoryMovementUseCase;
import com.jclinical.inventory.domain.ports.in.ManageMaterialUseCase;
import com.jclinical.patients.domain.model.Patient;
import com.jclinical.patients.domain.ports.in.RegisterPatientUseCase;
import com.jclinical.treatments.domain.model.Quotation;
import com.jclinical.treatments.domain.model.QuotationStatus;
import com.jclinical.treatments.domain.model.TreatmentCatalogItem;
import com.jclinical.treatments.domain.ports.in.ManageQuotationUseCase;
import com.jclinical.treatments.domain.ports.in.ManageTreatmentCatalogUseCase;
import com.jclinical.users.domain.model.User;
import com.jclinical.users.domain.model.UserPreRegistration;
import com.jclinical.users.domain.ports.in.RegisterUserUseCase;
import com.jclinical.users.domain.ports.in.VerifyUserEmailUseCase;
import com.jclinical.users.domain.ports.out.UserPreRegistrationRepositoryPort;
import com.jclinical.users.domain.ports.out.UserRepositoryPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.ApplicationArguments;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DevDataSeederTest {

    private final RegisterUserUseCase registerUser = mock(RegisterUserUseCase.class);
    private final VerifyUserEmailUseCase verifyEmail = mock(VerifyUserEmailUseCase.class);
    private final UserPreRegistrationRepositoryPort preRegistrations = mock(UserPreRegistrationRepositoryPort.class);
    private final UserRepositoryPort users = mock(UserRepositoryPort.class);
    private final ManageClinicUseCase clinics = mock(ManageClinicUseCase.class);
    private final ManageMaterialUseCase materials = mock(ManageMaterialUseCase.class);
    private final ManageInventoryMovementUseCase movements = mock(ManageInventoryMovementUseCase.class);
    private final RegisterPatientUseCase patients = mock(RegisterPatientUseCase.class);
    private final ManageTreatmentCatalogUseCase catalog = mock(ManageTreatmentCatalogUseCase.class);
    private final ManageQuotationUseCase quotations = mock(ManageQuotationUseCase.class);
    private final TransactionalPlanAssigner planAssigner = mock(TransactionalPlanAssigner.class);
    private final UUID userId = UUID.randomUUID();
    private final UUID clinicId = UUID.randomUUID();
    private final UUID patientId = UUID.randomUUID();
    private final UUID glovesId = UUID.randomUUID();
    private final UUID lidocaineId = UUID.randomUUID();
    private final UUID brushId = UUID.randomUUID();
    private DevDataSeeder seeder;

    @BeforeEach
    void setUp() {
        seeder = new DevDataSeeder(registerUser, verifyEmail, preRegistrations, users, clinics, materials, movements, patients, catalog, quotations, planAssigner);
        ReflectionTestUtils.setField(seeder, "email", "demo@example.com");
        ReflectionTestUtils.setField(seeder, "password", "demo-password");
        ReflectionTestUtils.setField(seeder, "fullName", "Usuario Demo");
        ReflectionTestUtils.setField(seeder, "clinicName", "Clínica Demo");
    }

    @Test
    void skipsTheSeedWhenTheConfiguredUserAlreadyExists() {
        when(users.existsByEmail("demo@example.com")).thenReturn(true);

        seeder.run(mock(ApplicationArguments.class));

        verify(registerUser, never()).registerUser(any());
        verify(clinics, never()).getClinicsByOwner(any());
        verify(materials, never()).createMaterial(any(), any(), any());
    }

    @Test
    void createsDemoUserInventoryPatientCatalogAndAcceptedQuotation() {
        when(users.existsByEmail("demo@example.com")).thenReturn(false);
        UserPreRegistration preRegistration = mock(UserPreRegistration.class);
        when(preRegistration.getVerificationToken()).thenReturn("verify-token");
        when(preRegistrations.findByEmail("demo@example.com")).thenReturn(Optional.of(preRegistration));
        User user = mock(User.class);
        when(user.getId()).thenReturn(userId);
        when(users.findByEmail("demo@example.com")).thenReturn(Optional.of(user));
        Clinic clinic = mock(Clinic.class);
        when(clinic.getId()).thenReturn(clinicId);
        when(clinics.getClinicsByOwner(userId)).thenReturn(List.of(clinic));

        Material gloves = material(glovesId, "Guantes de latex talla M", "0.85");
        Material lidocaine = material(lidocaineId, "Lidocaina 2% con epinefrina", "6.50");
        Material brush = material(brushId, "Cepillo dental adulto", "18.00");
        when(materials.createMaterial(eq(userId), eq(clinicId), any())).thenReturn(gloves, lidocaine, brush);
        Patient patient = mock(Patient.class);
        when(patient.getId()).thenReturn(patientId);
        when(patient.getFirstName()).thenReturn("Juan");
        when(patient.getLastNamePaterno()).thenReturn("Perez");
        when(patient.getCurp()).thenReturn("PELJ900101HDFLPR01");
        when(patients.registerPatient(any())).thenReturn(patient);
        TreatmentCatalogItem cleaning = catalogItem("Limpieza dental profunda", "400.00");
        TreatmentCatalogItem rootCanal = catalogItem("Endodoncia molar", "1500.00");
        when(catalog.createCatalogItem(eq(userId), eq(clinicId), any())).thenReturn(cleaning, rootCanal);
        Quotation quotation = mock(Quotation.class);
        when(quotation.getId()).thenReturn(UUID.randomUUID());
        when(quotation.grandTotal()).thenReturn(BigDecimal.valueOf(2150));
        when(quotations.createQuotation(eq(patientId), eq(clinicId), eq(userId), any())).thenReturn(quotation);

        seeder.run(mock(ApplicationArguments.class));

        verify(registerUser).registerUser(any(RegisterUserUseCase.RegisterUserCommand.class));
        verify(verifyEmail).verifyEmail("demo@example.com", "verify-token");
        verify(clinics).updateSpecialty(userId, clinicId, ClinicSpecialty.ODONTOLOGIA);
        verify(planAssigner).assign(new AssignPlanCommand(
                clinicId, ClinicPlanCode.MAX, PlanStatus.ACTIVE, 0, 0L, null, "Siembra de demostracion"));
        verify(materials, times(3)).createMaterial(eq(userId), eq(clinicId), any());
        verify(movements, times(4)).registerPurchaseEntry(eq(userId), eq(clinicId), any(), any());
        verify(movements).registerAdjustment(eq(userId), eq(clinicId), eq(lidocaineId), any());
        verify(movements).registerSaleExit(eq(userId), eq(clinicId), eq(brushId), any());
        verify(patients).registerPatient(any(RegisterPatientUseCase.RegisterPatientCommand.class));
        verify(catalog, times(2)).createCatalogItem(eq(userId), eq(clinicId), any());
        verify(quotations).createQuotation(eq(patientId), eq(clinicId), eq(userId), any(ManageQuotationUseCase.CreateQuotationCommand.class));
        verify(quotations).transitionStatus(quotation.getId(), patientId, clinicId, userId, QuotationStatus.SENT);
        verify(quotations).transitionStatus(quotation.getId(), patientId, clinicId, userId, QuotationStatus.ACCEPTED);
    }

    @Test
    void leavesTheAccountWithoutDemoDataWhenNoClinicWasProvisioned() {
        when(users.existsByEmail("demo@example.com")).thenReturn(false);
        UserPreRegistration preRegistration = mock(UserPreRegistration.class);
        when(preRegistration.getVerificationToken()).thenReturn("verify-token");
        when(preRegistrations.findByEmail("demo@example.com")).thenReturn(Optional.of(preRegistration));
        User user = mock(User.class);
        when(user.getId()).thenReturn(userId);
        when(users.findByEmail("demo@example.com")).thenReturn(Optional.of(user));
        when(clinics.getClinicsByOwner(userId)).thenReturn(List.of());

        seeder.run(mock(ApplicationArguments.class));

        verify(clinics, never()).updateSpecialty(any(), any(), any());
        verify(planAssigner, never()).assign(any());
        verify(materials, never()).createMaterial(any(), any(), any());
        verify(patients, never()).registerPatient(any());
    }

    @Test
    void failsClearlyWhenRegistrationDidNotCreateItsExpectedPreRegistration() {
        when(users.existsByEmail("demo@example.com")).thenReturn(false);
        when(preRegistrations.findByEmail("demo@example.com")).thenReturn(Optional.empty());

        assertThrows(IllegalStateException.class, () -> seeder.run(mock(ApplicationArguments.class)));
        verify(verifyEmail, never()).verifyEmail(any(), any());
    }

    private static Material material(UUID id, String name, String unitCost) {
        Material material = mock(Material.class);
        when(material.getId()).thenReturn(id);
        when(material.getName()).thenReturn(name);
        when(material.getUnitCost()).thenReturn(new BigDecimal(unitCost));
        return material;
    }

    private static TreatmentCatalogItem catalogItem(String name, String price) {
        TreatmentCatalogItem item = mock(TreatmentCatalogItem.class);
        when(item.getName()).thenReturn(name);
        when(item.getDefaultPrice()).thenReturn(new BigDecimal(price));
        return item;
    }
}
