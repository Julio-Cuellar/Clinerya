package com.jclinical.staff.domain.service;

import com.jclinical.staff.domain.model.ClinicStaff;
import com.jclinical.staff.domain.model.ClinicStaffInvitation;
import com.jclinical.staff.domain.model.DoctorProfile;
import com.jclinical.core.plan.ClinicPlanCode;
import com.jclinical.core.plan.ClinicPlanEntitlementPort;
import com.jclinical.core.plan.PlanFeatureNotIncludedException;
import com.jclinical.core.plan.PlanLimitExceededException;
import com.jclinical.core.plan.PlanLimitType;
import com.jclinical.core.plan.PlanSnapshot;
import com.jclinical.core.plan.PlanStatus;
import com.jclinical.core.security.StaffPermission;
import com.jclinical.staff.domain.model.StaffPermissionOverride;
import com.jclinical.staff.domain.model.StaffPermissionOverrideState;
import com.jclinical.staff.domain.model.StaffRole;
import com.jclinical.staff.domain.ports.in.ManageClinicStaffUseCase.PermissionChange;
import com.jclinical.staff.domain.ports.in.ManageClinicStaffUseCase.PermissionSummary;
import com.jclinical.staff.domain.ports.in.ManageClinicStaffUseCase.StaffInvitationSummary;
import com.jclinical.staff.domain.ports.in.ManageClinicStaffUseCase.StaffSummary;
import com.jclinical.staff.domain.ports.out.ClinicStaffInvitationRepositoryPort;
import com.jclinical.staff.domain.ports.out.ClinicStaffRepositoryPort;
import com.jclinical.staff.domain.ports.out.DoctorProfileRepositoryPort;
import com.jclinical.staff.domain.ports.out.StaffPermissionOverrideRepositoryPort;
import com.jclinical.staff.domain.ports.out.StaffInvitationNotifierPort;
import com.jclinical.staff.domain.ports.out.UserDirectoryPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClinicStaffServiceTest {

    private final InMemoryClinicStaffRepository staffRepository = new InMemoryClinicStaffRepository();
    private final InMemoryDoctorProfileRepository doctorProfileRepository = new InMemoryDoctorProfileRepository();
    private final InMemoryUserDirectory userDirectory = new InMemoryUserDirectory();
    private final InMemoryInvitationRepository invitationRepository = new InMemoryInvitationRepository();
    private final InMemoryPermissionOverrideRepository permissionRepository = new InMemoryPermissionOverrideRepository();
    private final StaffInvitationNotifierPort invitationNotifier = (email, role, token, expiresAt) -> { };
    private final java.util.Map<UUID, PlanSnapshot> plans = new java.util.HashMap<>();
    private boolean planPortFails;
    private final java.util.Map<UUID, UUID> owners = new java.util.HashMap<>();
    private boolean defaultToMax = true;
    private ClinicStaffService service;

    @BeforeEach
    void setUp() {
        service = new ClinicStaffService(
                staffRepository,
                doctorProfileRepository,
                userDirectory,
                invitationRepository,
                permissionRepository,
                invitationNotifier,
                this::findPlan,
                clinicId -> Optional.ofNullable(owners.get(clinicId)));
    }

    private Optional<PlanSnapshot> findPlan(UUID clinicId) {
        if (planPortFails) {
            throw new IllegalStateException("puerto de planes caido");
        }
        PlanSnapshot explicit = plans.get(clinicId);
        if (explicit != null) {
            return Optional.of(explicit);
        }
        return defaultToMax
                ? Optional.of(new PlanSnapshot(ClinicPlanCode.MAX, PlanStatus.ACTIVE, 0, 0L))
                : Optional.empty();
    }

    @Test
    void addsDoctorCreatesProfileAndListsActiveStaff() {
        UUID clinicId = UUID.randomUUID();
        UUID userId = userDirectory.addUser("doctor@clinerya.com", "Dra. Ana Lopez");

        StaffSummary summary = service.addStaff(clinicId, " Doctor@Clinerya.com ", StaffRole.DOCTOR);

        assertEquals(clinicId, summary.clinicId());
        assertEquals(userId, summary.userId());
        assertEquals(StaffRole.DOCTOR, summary.role());
        assertEquals("Dra. Ana Lopez", summary.fullName());
        assertEquals(1, doctorProfileRepository.profiles.size());
        assertEquals(1, service.listStaffByClinic(clinicId, StaffRole.DOCTOR).size());
        assertTrue(summary.practitioner());
        assertEquals(1, service.listPractitioners(clinicId).size());
        assertTrue(service.getActiveStaffByUserAndClinic(userId, clinicId).isPresent());
        assertTrue(service.getActiveStaffById(summary.staffId(), clinicId).isPresent());
    }

    @Test
    void rejectsDuplicateActiveStaffAndReactivatesInactiveStaff() {
        UUID clinicId = UUID.randomUUID();
        UUID userId = userDirectory.addUser("recepcion@clinerya.com", "Recepcion");
        StaffSummary first = service.addStaff(clinicId, "recepcion@clinerya.com", StaffRole.RECEPTIONIST);

        assertThrows(IllegalStateException.class,
                () -> service.addStaff(clinicId, "recepcion@clinerya.com", StaffRole.ASSISTANT));

        service.removeStaff(clinicId, first.staffId());
        StaffSummary reactivated = service.addStaff(clinicId, "recepcion@clinerya.com", StaffRole.ASSISTANT);

        assertEquals(first.staffId(), reactivated.staffId());
        assertEquals(userId, reactivated.userId());
        assertEquals(StaffRole.ASSISTANT, reactivated.role());
        assertTrue(staffRepository.findById(first.staffId()).orElseThrow().isActive());
    }

    @Test
    void managesInvitationsAndFiltersExpiredOnes() {
        UUID clinicId = UUID.randomUUID();
        userDirectory.addUser("registrado@clinerya.com", "Registrado");

        assertThrows(IllegalArgumentException.class,
                () -> service.inviteStaff(clinicId, "registrado@clinerya.com", StaffRole.ACCOUNTANT));

        StaffInvitationSummary invitation = service.inviteStaff(clinicId, " Nuevo@Clinerya.com ", StaffRole.ACCOUNTANT);
        StaffInvitationSummary reused = service.inviteStaff(clinicId, "nuevo@clinerya.com", StaffRole.ACCOUNTANT);

        assertEquals(invitation.invitationId(), reused.invitationId());
        assertEquals("nuevo@clinerya.com", invitation.email());
        assertNotNull(invitation.token());

        invitationRepository.save(ClinicStaffInvitation.builder()
                .id(UUID.randomUUID())
                .clinicId(clinicId)
                .email("expirada@clinerya.com")
                .role(StaffRole.ASSISTANT)
                .token("expired")
                .used(false)
                .createdAt(LocalDateTime.now().minusDays(2))
                .expiresAt(LocalDateTime.now().minusDays(1))
                .build());

        assertEquals(1, service.listInvitations(clinicId).size());
    }

    @Test
    void updatesRolesCreatesDoctorProfileAndProtectsAdminRole() {
        UUID clinicId = UUID.randomUUID();
        UUID assistantId = userDirectory.addUser("asistente@clinerya.com", "Asistente");
        StaffSummary assistant = service.addStaff(clinicId, "asistente@clinerya.com", StaffRole.ASSISTANT);

        StaffSummary updated = service.updateStaff(clinicId, assistant.staffId(), StaffRole.DOCTOR);

        assertEquals(assistantId, updated.userId());
        assertEquals(StaffRole.DOCTOR, updated.role());
        assertEquals(1, doctorProfileRepository.profiles.size());

        ClinicStaff admin = staff(clinicId, userDirectory.addUser("admin@clinerya.com", "Admin"), StaffRole.ADMIN);
        staffRepository.save(admin);

        assertThrows(IllegalStateException.class,
                () -> service.updateStaff(clinicId, admin.getId(), StaffRole.RECEPTIONIST));
    }

    @Test
    void calculatesAndUpdatesPermissionOverrides() {
        UUID clinicId = UUID.randomUUID();
        StaffSummary receptionist = service.addStaff(
                clinicId,
                emailFor(userDirectory.addUser("permisos@clinerya.com", "Permisos")),
                StaffRole.RECEPTIONIST);

        PermissionSummary defaults = service.getPermissions(clinicId, receptionist.staffId());

        assertTrue(enabled(defaults, StaffPermission.VIEW_AGENDA));
        assertFalse(enabled(defaults, StaffPermission.MANAGE_ACCOUNTING));

        List<PermissionChange> changes = new ArrayList<>();
        changes.add(new PermissionChange(StaffPermission.MANAGE_ACCOUNTING, StaffPermissionOverrideState.GRANTED));
        changes.add(new PermissionChange(StaffPermission.VIEW_AGENDA, StaffPermissionOverrideState.REVOKED));
        changes.add(null);
        PermissionSummary updated = service.updatePermissions(clinicId, receptionist.staffId(), changes);

        assertTrue(enabled(updated, StaffPermission.MANAGE_ACCOUNTING));
        assertFalse(enabled(updated, StaffPermission.VIEW_AGENDA));
        assertEquals(2, permissionRepository.overrides.size());

        PermissionSummary inheritedAgain = service.updatePermissions(clinicId, receptionist.staffId(), List.of(
                new PermissionChange(StaffPermission.VIEW_AGENDA, StaffPermissionOverrideState.INHERIT)));

        assertTrue(enabled(inheritedAgain, StaffPermission.VIEW_AGENDA));
        assertEquals(1, permissionRepository.overrides.size());
    }

    @Test
    void accountantKeepsFinancialReportsAndGainsAdvancedReports() {
        UUID clinicId = UUID.randomUUID();
        StaffSummary accountant = service.addStaff(
                clinicId,
                emailFor(userDirectory.addUser("contador@clinerya.com", "Contador")),
                StaffRole.ACCOUNTANT);

        PermissionSummary defaults = service.getPermissions(clinicId, accountant.staffId());

        assertTrue(enabled(defaults, StaffPermission.VIEW_FINANCIAL_REPORTS));
        assertTrue(enabled(defaults, StaffPermission.VIEW_ADVANCED_REPORTS));
    }

    @Test
    void anOverrideGrantedOutsideThePlanDoesNotEnableTheFeature() {
        UUID clinicId = UUID.randomUUID();
        plans.put(clinicId, new PlanSnapshot(ClinicPlanCode.PLUS, PlanStatus.ACTIVE, 0, 0L));
        StaffSummary receptionist = service.addStaff(
                clinicId, emailFor(userDirectory.addUser("plus@clinerya.com", "Plus")), StaffRole.RECEPTIONIST);
        permissionRepository.save(StaffPermissionOverride.builder()
                .id(UUID.randomUUID()).clinicId(clinicId).staffId(receptionist.staffId())
                .permission(StaffPermission.MANAGE_PAYROLL).state(StaffPermissionOverrideState.GRANTED).build());

        PermissionSummary summary = service.getPermissions(clinicId, receptionist.staffId());

        assertFalse(enabled(summary, StaffPermission.MANAGE_PAYROLL));
        assertFalse(includedInPlan(summary, StaffPermission.MANAGE_PAYROLL));
        assertTrue(enabled(summary, StaffPermission.VIEW_AGENDA));
        assertTrue(includedInPlan(summary, StaffPermission.VIEW_AGENDA));
    }

    @Test
    void roleDefaultsAreCappedByThePlan() {
        UUID clinicId = UUID.randomUUID();
        plans.put(clinicId, new PlanSnapshot(ClinicPlanCode.PLUS, PlanStatus.ACTIVE, 0, 0L));
        StaffSummary accountant = service.addStaff(
                clinicId, emailFor(userDirectory.addUser("conta-plus@clinerya.com", "Conta")), StaffRole.ACCOUNTANT);

        PermissionSummary summary = service.getPermissions(clinicId, accountant.staffId());

        assertTrue(enabled(summary, StaffPermission.VIEW_JOURNAL_ENTRIES));
        assertFalse(enabled(summary, StaffPermission.MANAGE_ACCOUNTING));
        assertFalse(enabled(summary, StaffPermission.VIEW_ADVANCED_REPORTS));
        assertFalse(enabled(summary, StaffPermission.VIEW_PAYROLL));
    }

    @Test
    void theSamePermissionBecomesAvailableWhenThePlanIncludesIt() {
        UUID clinicId = UUID.randomUUID();
        plans.put(clinicId, new PlanSnapshot(ClinicPlanCode.PRO, PlanStatus.ACTIVE, 0, 0L));
        StaffSummary accountant = service.addStaff(
                clinicId, emailFor(userDirectory.addUser("conta-pro@clinerya.com", "Conta")), StaffRole.ACCOUNTANT);

        PermissionSummary summary = service.getPermissions(clinicId, accountant.staffId());

        assertTrue(enabled(summary, StaffPermission.MANAGE_ACCOUNTING));
        assertFalse(enabled(summary, StaffPermission.VIEW_ADVANCED_REPORTS));
    }

    @Test
    void receptionistCanOperateCodiPaymentsButNotConfigureIntegrations() {
        UUID clinicId = UUID.randomUUID();
        plans.put(clinicId, new PlanSnapshot(ClinicPlanCode.PRO, PlanStatus.ACTIVE, 0, 0L));
        StaffSummary receptionist = service.addStaff(clinicId,
                emailFor(userDirectory.addUser("reception-codi@clinerya.com", "Recepcion")), StaffRole.RECEPTIONIST);

        PermissionSummary summary = service.getPermissions(clinicId, receptionist.staffId());

        assertTrue(enabled(summary, StaffPermission.MANAGE_CODI_PAYMENTS));
        assertFalse(enabled(summary, StaffPermission.MANAGE_INTEGRATIONS));
    }

    @Test
    void adminKeepsRoleAuthorityButIsCappedByThePlan() {
        UUID clinicId = UUID.randomUUID();
        plans.put(clinicId, new PlanSnapshot(ClinicPlanCode.PLUS, PlanStatus.ACTIVE, 0, 0L));
        StaffSummary admin = service.addStaff(
                clinicId, emailFor(userDirectory.addUser("admin-plus@clinerya.com", "Admin")), StaffRole.ADMIN);

        PermissionSummary summary = service.getPermissions(clinicId, admin.staffId());

        assertTrue(enabled(summary, StaffPermission.MANAGE_STAFF));
        assertTrue(enabled(summary, StaffPermission.VIEW_AGENDA));
        assertFalse(enabled(summary, StaffPermission.MANAGE_PAYROLL));
        assertFalse(enabled(summary, StaffPermission.MANAGE_INTEGRATIONS));
    }

    @Test
    void aLapsedPlanTurnsOffWritesButKeepsViewsAndPatientExportEvenForAdmin() {
        UUID clinicId = UUID.randomUUID();
        plans.put(clinicId, new PlanSnapshot(ClinicPlanCode.MAX, PlanStatus.LAPSED, 0, 0L));
        StaffSummary admin = service.addStaff(
                clinicId, emailFor(userDirectory.addUser("admin-vencido@clinerya.com", "Admin")), StaffRole.ADMIN);

        PermissionSummary summary = service.getPermissions(clinicId, admin.staffId());

        assertTrue(enabled(summary, StaffPermission.VIEW_PATIENTS));
        // Lo clinico depende de que el administrador atienda pacientes (no del plan): aqui no atiende.
        assertFalse(enabled(summary, StaffPermission.VIEW_MEDICAL_RECORDS));
        assertTrue(enabled(summary, StaffPermission.VIEW_AGENDA));
        assertTrue(enabled(summary, StaffPermission.EXPORT_PATIENTS));
        assertFalse(enabled(summary, StaffPermission.CREATE_PATIENTS));
        assertFalse(enabled(summary, StaffPermission.CREATE_APPOINTMENTS));
        assertFalse(enabled(summary, StaffPermission.MANAGE_CASH));
        assertFalse(enabled(summary, StaffPermission.MANAGE_STAFF));
        // El plan sigue incluyendo la funcion: solo esta apagada por el vencimiento, y la pantalla puede decirlo.
        assertTrue(summary.permissions().stream()
                .filter(item -> item.permission() == StaffPermission.CREATE_PATIENTS)
                .allMatch(item -> item.includedInPlan()));
    }

    @Test
    void theGracePeriodStillAllowsEverythingThePlanIncludes() {
        UUID clinicId = UUID.randomUUID();
        plans.put(clinicId, new PlanSnapshot(ClinicPlanCode.MAX, PlanStatus.GRACE, 0, 0L));
        StaffSummary admin = service.addStaff(
                clinicId, emailFor(userDirectory.addUser("admin-gracia@clinerya.com", "Admin")), StaffRole.ADMIN);

        PermissionSummary summary = service.getPermissions(clinicId, admin.staffId());

        assertTrue(enabled(summary, StaffPermission.CREATE_PATIENTS));
        assertTrue(enabled(summary, StaffPermission.MANAGE_CASH));
    }

    @Test
    void aClinicWithoutPlanHasNoEffectivePermissionsNotEvenForAdmin() {
        UUID clinicId = UUID.randomUUID();
        StaffSummary admin = service.addStaff(
                clinicId, emailFor(userDirectory.addUser("admin-sin@clinerya.com", "Admin")), StaffRole.ADMIN);
        defaultToMax = false;

        PermissionSummary summary = service.getPermissions(clinicId, admin.staffId());

        assertTrue(summary.permissions().stream().noneMatch(item -> item.enabled()));
        assertTrue(summary.permissions().stream().noneMatch(item -> item.includedInPlan()));
    }

    @Test
    void failsClosedWhenThePlanPortThrows() {
        UUID clinicId = UUID.randomUUID();
        StaffSummary admin = service.addStaff(
                clinicId, emailFor(userDirectory.addUser("admin-caido@clinerya.com", "Admin")), StaffRole.ADMIN);
        planPortFails = true;

        PermissionSummary summary = service.getPermissions(clinicId, admin.staffId());

        assertTrue(summary.permissions().stream().noneMatch(item -> item.enabled()));
    }

    @Test
    void grantingAPermissionOutsideThePlanIsRejectedWithTheRequiredPlan() {
        UUID clinicId = UUID.randomUUID();
        plans.put(clinicId, new PlanSnapshot(ClinicPlanCode.PLUS, PlanStatus.ACTIVE, 0, 0L));
        StaffSummary receptionist = service.addStaff(
                clinicId, emailFor(userDirectory.addUser("grant@clinerya.com", "Grant")), StaffRole.RECEPTIONIST);

        PlanFeatureNotIncludedException ex = assertThrows(PlanFeatureNotIncludedException.class,
                () -> service.updatePermissions(clinicId, receptionist.staffId(), List.of(
                        new PermissionChange(StaffPermission.MANAGE_ACCOUNTING, StaffPermissionOverrideState.GRANTED))));

        assertEquals(StaffPermission.MANAGE_ACCOUNTING, ex.permission());
        assertEquals(ClinicPlanCode.PRO, ex.requiredPlan());
        assertTrue(permissionRepository.overrides.isEmpty());
    }

    @Test
    void revokingOrInheritingAPermissionOutsideThePlanIsStillAllowed() {
        UUID clinicId = UUID.randomUUID();
        plans.put(clinicId, new PlanSnapshot(ClinicPlanCode.PLUS, PlanStatus.ACTIVE, 0, 0L));
        StaffSummary receptionist = service.addStaff(
                clinicId, emailFor(userDirectory.addUser("revoke@clinerya.com", "Revoke")), StaffRole.RECEPTIONIST);

        service.updatePermissions(clinicId, receptionist.staffId(), List.of(
                new PermissionChange(StaffPermission.MANAGE_ACCOUNTING, StaffPermissionOverrideState.REVOKED),
                new PermissionChange(StaffPermission.MANAGE_PAYROLL, StaffPermissionOverrideState.INHERIT)));

        assertEquals(1, permissionRepository.overrides.size());
    }

    @Test
    void grantingWithoutAnyPlanIsRejected() {
        UUID clinicId = UUID.randomUUID();
        StaffSummary receptionist = service.addStaff(
                clinicId, emailFor(userDirectory.addUser("sinplan@clinerya.com", "SinPlan")), StaffRole.RECEPTIONIST);
        defaultToMax = false;

        assertThrows(PlanFeatureNotIncludedException.class,
                () -> service.updatePermissions(clinicId, receptionist.staffId(), List.of(
                        new PermissionChange(StaffPermission.VIEW_AGENDA, StaffPermissionOverrideState.GRANTED))));
    }

    @Test
    void userLimitCountsCollaboratorsButNotTheOwner() {
        UUID clinicId = UUID.randomUUID();
        plans.put(clinicId, new PlanSnapshot(ClinicPlanCode.PLUS, PlanStatus.ACTIVE, 0, 0L));
        seedOwner(clinicId);

        service.addStaff(clinicId, emailFor(userDirectory.addUser("u1@clinerya.com", "U1")), StaffRole.RECEPTIONIST);
        service.addStaff(clinicId, emailFor(userDirectory.addUser("u2@clinerya.com", "U2")), StaffRole.ASSISTANT);

        PlanLimitExceededException ex = assertThrows(PlanLimitExceededException.class, () -> service.addStaff(
                clinicId, emailFor(userDirectory.addUser("u3@clinerya.com", "U3")), StaffRole.ASSISTANT));
        assertEquals(PlanLimitType.USERS, ex.limitType());
        assertEquals(2, ex.limit());
        assertEquals(2, ex.current());
    }

    @Test
    void extraUsersRaiseTheLimit() {
        UUID clinicId = UUID.randomUUID();
        plans.put(clinicId, new PlanSnapshot(ClinicPlanCode.PLUS, PlanStatus.ACTIVE, 1, 0L));
        seedOwner(clinicId);

        for (int i = 1; i <= 3; i++) {
            service.addStaff(clinicId, emailFor(userDirectory.addUser("x" + i + "@clinerya.com", "X" + i)), StaffRole.ASSISTANT);
        }

        assertThrows(PlanLimitExceededException.class, () -> service.addStaff(
                clinicId, emailFor(userDirectory.addUser("x4@clinerya.com", "X4")), StaffRole.ASSISTANT));
    }

    @Test
    void reactivatingAnInactiveMemberAlsoNeedsASeat() {
        UUID clinicId = UUID.randomUUID();
        plans.put(clinicId, new PlanSnapshot(ClinicPlanCode.PLUS, PlanStatus.ACTIVE, 0, 0L));
        seedOwner(clinicId);
        StaffSummary first = service.addStaff(clinicId, emailFor(userDirectory.addUser("r1@clinerya.com", "R1")), StaffRole.ASSISTANT);
        service.addStaff(clinicId, emailFor(userDirectory.addUser("r2@clinerya.com", "R2")), StaffRole.ASSISTANT);
        service.removeStaff(clinicId, first.staffId());
        service.addStaff(clinicId, emailFor(userDirectory.addUser("r3@clinerya.com", "R3")), StaffRole.ASSISTANT);

        assertThrows(PlanLimitExceededException.class,
                () -> service.addStaff(clinicId, "r1@clinerya.com", StaffRole.ASSISTANT));
    }

    @Test
    void exceedingTheLimitNeverDeactivatesExistingStaff() {
        UUID clinicId = UUID.randomUUID();
        seedOwner(clinicId);
        for (int i = 1; i <= 4; i++) {
            service.addStaff(clinicId, emailFor(userDirectory.addUser("m" + i + "@clinerya.com", "M" + i)), StaffRole.ASSISTANT);
        }
        plans.put(clinicId, new PlanSnapshot(ClinicPlanCode.PLUS, PlanStatus.ACTIVE, 0, 0L));

        assertEquals(5, service.listStaffByClinic(clinicId, null).size());
        assertThrows(PlanLimitExceededException.class, () -> service.addStaff(
                clinicId, emailFor(userDirectory.addUser("m5@clinerya.com", "M5")), StaffRole.ASSISTANT));
        assertEquals(5, service.listStaffByClinic(clinicId, null).size());
    }

    @Test
    void requireSeatAvailableBlocksInvitationRedemptionAtTheLimit() {
        UUID clinicId = UUID.randomUUID();
        plans.put(clinicId, new PlanSnapshot(ClinicPlanCode.PLUS, PlanStatus.ACTIVE, 0, 0L));
        seedOwner(clinicId);
        service.requireSeatAvailable(clinicId);
        service.addStaff(clinicId, emailFor(userDirectory.addUser("i1@clinerya.com", "I1")), StaffRole.ASSISTANT);
        service.addStaff(clinicId, emailFor(userDirectory.addUser("i2@clinerya.com", "I2")), StaffRole.ASSISTANT);

        assertThrows(PlanLimitExceededException.class, () -> service.requireSeatAvailable(clinicId));
    }

    @Test
    void pendingInvitationsDoNotConsumeSeats() {
        UUID clinicId = UUID.randomUUID();
        plans.put(clinicId, new PlanSnapshot(ClinicPlanCode.PLUS, PlanStatus.ACTIVE, 0, 0L));
        seedOwner(clinicId);
        service.inviteStaff(clinicId, "pend1@clinerya.com", StaffRole.ASSISTANT);
        service.inviteStaff(clinicId, "pend2@clinerya.com", StaffRole.ASSISTANT);
        service.inviteStaff(clinicId, "pend3@clinerya.com", StaffRole.ASSISTANT);

        service.requireSeatAvailable(clinicId);
    }

    @Test
    void aClinicWithoutPlanCannotAddStaff() {
        defaultToMax = false;
        UUID clinicId = UUID.randomUUID();
        seedOwner(clinicId);

        assertThrows(PlanLimitExceededException.class, () -> service.addStaff(
                clinicId, emailFor(userDirectory.addUser("np@clinerya.com", "NP")), StaffRole.ASSISTANT));
    }

    private void seedOwner(UUID clinicId) {
        UUID ownerUserId = userDirectory.addUser("owner-" + clinicId + "@clinerya.com", "Propietario");
        owners.put(clinicId, ownerUserId);
        staffRepository.save(ClinicStaff.builder().id(UUID.randomUUID()).clinicId(clinicId).userId(ownerUserId)
                .role(StaffRole.CLINIC_ADMIN).active(true).build());
    }

    @Test
        void adminNonClinicalPermissionsAreAlwaysEnabledAndCannotBeOverridden() {
        UUID clinicId = UUID.randomUUID();
        ClinicStaff admin = staff(clinicId, userDirectory.addUser("root@clinerya.com", "Root"), StaffRole.ADMIN);
        staffRepository.save(admin);

        PermissionSummary summary = service.getPermissions(clinicId, admin.getId());

        assertTrue(summary.permissions().stream()
                .filter(item -> !item.permission().isClinical())
                .allMatch(item -> item.enabled() && item.locked()));
        assertTrue(summary.permissions().stream()
                .filter(item -> item.permission().isClinical())
                .noneMatch(item -> item.enabled()));
        assertThrows(IllegalStateException.class, () -> service.updatePermissions(clinicId, admin.getId(), List.of(
                new PermissionChange(StaffPermission.VIEW_AGENDA, StaffPermissionOverrideState.REVOKED))));
    }

    private static boolean includedInPlan(PermissionSummary summary, StaffPermission permission) {
        return summary.permissions().stream()
                .filter(item -> item.permission() == permission)
                .findFirst()
                .orElseThrow()
                .includedInPlan();
    }

    @Test
    void clinicAdminWhoDoesNotAttendPatientsHasNoClinicalAccessButKeepsTheCatalog() {
        UUID clinicId = UUID.randomUUID();
        ClinicStaff owner = staff(clinicId, userDirectory.addUser("duena@clinerya.com", "Duena"), StaffRole.CLINIC_ADMIN);
        staffRepository.save(owner);

        PermissionSummary summary = service.getPermissions(clinicId, owner.getId());

        assertFalse(enabled(summary, StaffPermission.VIEW_MEDICAL_RECORDS));
        assertFalse(enabled(summary, StaffPermission.EDIT_MEDICAL_RECORDS));
        assertFalse(enabled(summary, StaffPermission.MANAGE_QUOTATIONS));
        assertFalse(enabled(summary, StaffPermission.CREATE_VISITS));
        assertTrue(enabled(summary, StaffPermission.MANAGE_TREATMENT_CATALOG));
        assertTrue(enabled(summary, StaffPermission.VIEW_TREATMENTS));
        assertTrue(enabled(summary, StaffPermission.CREATE_APPOINTMENTS));
        assertTrue(enabled(summary, StaffPermission.MANAGE_STAFF_PERMISSIONS));
        assertTrue(service.listPractitioners(clinicId).isEmpty());
    }

    @Test
    void clinicAdminWhoAttendsPatientsIsAPractitionerWithClinicalAccess() {
        UUID clinicId = UUID.randomUUID();
        ClinicStaff owner = staff(clinicId, userDirectory.addUser("dra@clinerya.com", "Dra. Duena"), StaffRole.CLINIC_ADMIN);
        staffRepository.save(owner);

        var practice = service.updateClinicalPractice(clinicId, owner.getId(), true, " 1234 5678 ");

        assertTrue(practice.attendsPatients());
        assertTrue(practice.practitioner());
        assertEquals("12345678", practice.cedulaProfesional());
        assertEquals("EN_TRAMITE", practice.credentialStatus());
        PermissionSummary summary = service.getPermissions(clinicId, owner.getId());
        assertTrue(enabled(summary, StaffPermission.VIEW_MEDICAL_RECORDS));
        assertTrue(enabled(summary, StaffPermission.EDIT_MEDICAL_RECORDS));
        assertTrue(enabled(summary, StaffPermission.MANAGE_QUOTATIONS));
        List<StaffSummary> practitioners = service.listPractitioners(clinicId);
        assertEquals(1, practitioners.size());
        assertTrue(practitioners.get(0).practitioner());

        service.updateClinicalPractice(clinicId, owner.getId(), false, null);

        assertFalse(enabled(service.getPermissions(clinicId, owner.getId()), StaffPermission.VIEW_MEDICAL_RECORDS));
        assertTrue(service.listPractitioners(clinicId).isEmpty());
        assertEquals("12345678", doctorProfileRepository.profiles.get(0).getCedulaProfesional());
    }

    @Test
    void attendingPatientsRequiresAValidCedula() {
        UUID clinicId = UUID.randomUUID();
        ClinicStaff owner = staff(clinicId, userDirectory.addUser("sin-cedula@clinerya.com", "Sin cedula"), StaffRole.CLINIC_ADMIN);
        staffRepository.save(owner);

        assertThrows(IllegalArgumentException.class, () -> service.updateClinicalPractice(clinicId, owner.getId(), true, null));
        assertThrows(IllegalArgumentException.class, () -> service.updateClinicalPractice(clinicId, owner.getId(), true, "12AB"));
        assertFalse(staffRepository.findById(owner.getId()).orElseThrow().isAttendsPatients());
    }

    @Test
    void onlyAdministratorsChooseWhetherTheyAttendPatients() {
        UUID clinicId = UUID.randomUUID();
        StaffSummary receptionist = service.addStaff(
                clinicId,
                emailFor(userDirectory.addUser("recepcionista@clinerya.com", "Recepcionista")),
                StaffRole.RECEPTIONIST);

        assertThrows(IllegalStateException.class,
                () -> service.updateClinicalPractice(clinicId, receptionist.staffId(), true, "1234567"));
    }

    @Test
    void clinicalPermissionsOfAnAdministratorCannotBeGrantedByHand() {
        UUID clinicId = UUID.randomUUID();
        ClinicStaff owner = staff(clinicId, userDirectory.addUser("admin-clinica@clinerya.com", "Admin"), StaffRole.CLINIC_ADMIN);
        staffRepository.save(owner);

        assertThrows(IllegalStateException.class, () -> service.updatePermissions(clinicId, owner.getId(), List.of(
                new PermissionChange(StaffPermission.VIEW_MEDICAL_RECORDS, StaffPermissionOverrideState.GRANTED))));

        // La pantalla de permisos reenvia la lista completa: lo clinico llega como INHERIT y no debe estorbar.
        PermissionSummary updated = service.updatePermissions(clinicId, owner.getId(), List.of(
                new PermissionChange(StaffPermission.VIEW_MEDICAL_RECORDS, StaffPermissionOverrideState.INHERIT),
                new PermissionChange(StaffPermission.MANAGE_ACCOUNTING, StaffPermissionOverrideState.REVOKED)));

        assertFalse(enabled(updated, StaffPermission.VIEW_MEDICAL_RECORDS));
        assertFalse(enabled(updated, StaffPermission.MANAGE_ACCOUNTING));
        assertTrue(updated.permissions().stream()
                .filter(item -> item.permission() == StaffPermission.VIEW_MEDICAL_RECORDS)
                .findFirst().orElseThrow().locked());
    }

    @Test
    void doctorWithCedulaPromotedToClinicAdminKeepsAttendingPatients() {
        UUID clinicId = UUID.randomUUID();
        StaffSummary doctor = service.addStaff(
                clinicId,
                emailFor(userDirectory.addUser("doctor-admin@clinerya.com", "Doctor")),
                StaffRole.DOCTOR);
        doctorProfileRepository.profiles.get(0).setCedulaProfesional("7654321");

        StaffSummary promoted = service.updateStaff(clinicId, doctor.staffId(), StaffRole.CLINIC_ADMIN);

        assertTrue(promoted.practitioner());
        assertEquals(1, service.listPractitioners(clinicId).size());
    }

    private static boolean enabled(PermissionSummary summary, StaffPermission permission) {
        return summary.permissions().stream()
                .filter(item -> item.permission() == permission)
                .findFirst()
                .orElseThrow()
                .enabled();
    }

    private static ClinicStaff staff(UUID clinicId, UUID userId, StaffRole role) {
        return ClinicStaff.builder()
                .id(UUID.randomUUID())
                .clinicId(clinicId)
                .userId(userId)
                .role(role)
                .active(true)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();
    }

    private String emailFor(UUID userId) {
        return userDirectory.findUser(userId).orElseThrow().email();
    }

    private static final class InMemoryClinicStaffRepository implements ClinicStaffRepositoryPort {
        private final List<ClinicStaff> staff = new ArrayList<>();

        @Override
        public ClinicStaff save(ClinicStaff value) {
            staff.removeIf(existing -> existing.getId().equals(value.getId()));
            staff.add(value);
            return value;
        }

        @Override
        public Optional<ClinicStaff> findById(UUID id) {
            return staff.stream().filter(value -> id.equals(value.getId())).findFirst();
        }

        @Override
        public Optional<ClinicStaff> findByClinicIdAndUserId(UUID clinicId, UUID userId) {
            return staff.stream()
                    .filter(value -> clinicId.equals(value.getClinicId()))
                    .filter(value -> userId.equals(value.getUserId()))
                    .findFirst();
        }

        @Override
        public List<ClinicStaff> findByClinicId(UUID clinicId) {
            return staff.stream().filter(value -> clinicId.equals(value.getClinicId())).toList();
        }

        @Override
        public List<ClinicStaff> findByUserId(UUID userId) {
            return staff.stream().filter(value -> userId.equals(value.getUserId())).toList();
        }
    }

    private static final class InMemoryDoctorProfileRepository implements DoctorProfileRepositoryPort {
        private final List<DoctorProfile> profiles = new ArrayList<>();

        @Override
        public DoctorProfile save(DoctorProfile profile) {
            profiles.removeIf(existing -> existing.getId().equals(profile.getId()));
            profiles.add(profile);
            return profile;
        }

        @Override
        public Optional<DoctorProfile> findByClinicStaffId(UUID clinicStaffId) {
            return profiles.stream()
                    .filter(profile -> clinicStaffId.equals(profile.getClinicStaffId()))
                    .findFirst();
        }
    }

    private static final class InMemoryUserDirectory implements UserDirectoryPort {
        private final List<UserSummary> users = new ArrayList<>();

        UUID addUser(String email, String fullName) {
            UUID id = UUID.randomUUID();
            users.add(new UserSummary(id, fullName, email.trim().toLowerCase()));
            return id;
        }

        @Override
        public Optional<UserSummary> findUser(UUID userId) {
            return users.stream().filter(user -> userId.equals(user.id())).findFirst();
        }

        @Override
        public Optional<UserSummary> findByEmail(String email) {
            return users.stream()
                    .filter(user -> user.email().equals(email.trim().toLowerCase()))
                    .findFirst();
        }
    }

    private static final class InMemoryInvitationRepository implements ClinicStaffInvitationRepositoryPort {
        private final List<ClinicStaffInvitation> invitations = new ArrayList<>();

        @Override
        public ClinicStaffInvitation save(ClinicStaffInvitation invitation) {
            invitations.removeIf(existing -> existing.getId().equals(invitation.getId()));
            invitations.add(invitation);
            return invitation;
        }

        @Override
        public Optional<ClinicStaffInvitation> findByTokenAndUsedFalse(String token) {
            return invitations.stream()
                    .filter(invitation -> token.equals(invitation.getToken()))
                    .filter(invitation -> !invitation.isUsed())
                    .findFirst();
        }

        @Override
        public List<ClinicStaffInvitation> findByClinicIdAndUsedFalse(UUID clinicId) {
            return invitations.stream()
                    .filter(invitation -> clinicId.equals(invitation.getClinicId()))
                    .filter(invitation -> !invitation.isUsed())
                    .toList();
        }

        @Override
        public Optional<ClinicStaffInvitation> findByClinicIdAndEmailAndUsedFalse(UUID clinicId, String email) {
            return invitations.stream()
                    .filter(invitation -> clinicId.equals(invitation.getClinicId()))
                    .filter(invitation -> email.equals(invitation.getEmail()))
                    .filter(invitation -> !invitation.isUsed())
                    .findFirst();
        }
    }

    private static final class InMemoryPermissionOverrideRepository implements StaffPermissionOverrideRepositoryPort {
        private final List<StaffPermissionOverride> overrides = new ArrayList<>();

        @Override
        public StaffPermissionOverride save(StaffPermissionOverride override) {
            overrides.removeIf(existing -> existing.getId().equals(override.getId()));
            overrides.add(override);
            return override;
        }

        @Override
        public List<StaffPermissionOverride> findByClinicIdAndStaffId(UUID clinicId, UUID staffId) {
            return overrides.stream()
                    .filter(override -> clinicId.equals(override.getClinicId()))
                    .filter(override -> staffId.equals(override.getStaffId()))
                    .toList();
        }

        @Override
        public Optional<StaffPermissionOverride> findByClinicIdAndStaffIdAndPermission(UUID clinicId, UUID staffId, StaffPermission permission) {
            return overrides.stream()
                    .filter(override -> clinicId.equals(override.getClinicId()))
                    .filter(override -> staffId.equals(override.getStaffId()))
                    .filter(override -> permission == override.getPermission())
                    .findFirst();
        }

        @Override
        public void delete(StaffPermissionOverride override) {
            overrides.removeIf(existing -> existing.getId().equals(override.getId()));
        }
    }
}
