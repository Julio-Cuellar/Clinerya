package com.jclinical.core.plan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jclinical.core.security.StaffPermission;
import org.junit.jupiter.api.Test;

class PlanSnapshotTest {

    private static final long GIB = 1024L * 1024L * 1024L;

    @Test
    void userLimitAddsExtrasToThePlanIncludedUsers() {
        PlanSnapshot snapshot = new PlanSnapshot(ClinicPlanCode.PLUS, PlanStatus.ACTIVE, 3, 0);
        assertThat(snapshot.userLimit()).isEqualTo(5);
    }

    @Test
    void storageLimitAddsExtraBytesToThePlanStorage() {
        PlanSnapshot snapshot = new PlanSnapshot(ClinicPlanCode.PRO, PlanStatus.ACTIVE, 0, 50 * GIB);
        assertThat(snapshot.storageLimitBytes()).isEqualTo(70 * GIB);
    }

    @Test
    void maxHasFiveHundredGibOfStorageAndNoRoomCap() {
        PlanSnapshot snapshot = new PlanSnapshot(ClinicPlanCode.MAX, PlanStatus.ACTIVE, 0, 0);
        assertThat(snapshot.storageLimitBytes()).isEqualTo(500 * GIB);
        assertThat(snapshot.roomLimit()).isNull();
        assertThat(snapshot.userLimit()).isEqualTo(10);
    }

    @Test
    void activeAndGraceAllowWritesButLapsedIsReadOnly() {
        assertThat(new PlanSnapshot(ClinicPlanCode.PLUS, PlanStatus.ACTIVE, 0, 0).allowsWrites()).isTrue();
        assertThat(new PlanSnapshot(ClinicPlanCode.PLUS, PlanStatus.GRACE, 0, 0).allowsWrites()).isTrue();
        assertThat(new PlanSnapshot(ClinicPlanCode.PLUS, PlanStatus.LAPSED, 0, 0).allowsWrites()).isFalse();
    }

    @Test
    void includesChecksPlanPermissions() {
        PlanSnapshot plus = new PlanSnapshot(ClinicPlanCode.PLUS, PlanStatus.ACTIVE, 0, 0);
        assertThat(plus.includes(StaffPermission.VIEW_AGENDA)).isTrue();
        assertThat(plus.includes(StaffPermission.MANAGE_PAYROLL)).isFalse();
    }

    @Test
    void negativeExtrasAreRejected() {
        assertThatThrownBy(() -> new PlanSnapshot(ClinicPlanCode.PLUS, PlanStatus.ACTIVE, -1, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PlanSnapshot(ClinicPlanCode.PLUS, PlanStatus.ACTIVE, 0, -1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void limitExceptionCarriesTypeLimitAndCurrent() {
        PlanLimitExceededException ex = new PlanLimitExceededException(PlanLimitType.USERS, 5, 5);
        assertThat(ex.limitType()).isEqualTo(PlanLimitType.USERS);
        assertThat(ex.limit()).isEqualTo(5);
        assertThat(ex.current()).isEqualTo(5);
        assertThat(ex.getMessage()).isNotBlank();
    }

    @Test
    void lapsedPlanKeepsReadingAndPatientExportButNothingThatWrites() {
        PlanSnapshot lapsed = new PlanSnapshot(ClinicPlanCode.MAX, PlanStatus.LAPSED, 0, 0);

        assertThat(lapsed.enables(StaffPermission.VIEW_PATIENTS)).isTrue();
        assertThat(lapsed.enables(StaffPermission.VIEW_MEDICAL_RECORDS)).isTrue();
        assertThat(lapsed.enables(StaffPermission.VIEW_ACCOUNTING)).isTrue();
        assertThat(lapsed.enables(StaffPermission.EXPORT_PATIENTS)).isTrue();

        assertThat(lapsed.enables(StaffPermission.CREATE_APPOINTMENTS)).isFalse();
        assertThat(lapsed.enables(StaffPermission.CREATE_CLINICAL_NOTES)).isFalse();
        assertThat(lapsed.enables(StaffPermission.MANAGE_CASH)).isFalse();
        assertThat(lapsed.enables(StaffPermission.MANAGE_STAFF)).isFalse();
        assertThat(lapsed.enables(StaffPermission.MANAGE_CLINIC)).isFalse();
    }

    @Test
    void lapsedNeverEnablesAReadPermissionTheCodedPlanDoesNotInclude() {
        PlanSnapshot lapsedPlus = new PlanSnapshot(ClinicPlanCode.PLUS, PlanStatus.LAPSED, 0, 0);

        assertThat(lapsedPlus.enables(StaffPermission.VIEW_PAYROLL)).isFalse();
        assertThat(lapsedPlus.enables(StaffPermission.VIEW_PATIENTS)).isTrue();
    }

    @Test
    void activeAndGraceEnableEveryPermissionTheirPlanIncludes() {
        for (PlanStatus status : new PlanStatus[] {PlanStatus.ACTIVE, PlanStatus.GRACE}) {
            PlanSnapshot snapshot = new PlanSnapshot(ClinicPlanCode.PRO, status, 0, 0);
            for (StaffPermission permission : StaffPermission.values()) {
                assertThat(snapshot.enables(permission)).isEqualTo(snapshot.includes(permission));
            }
        }
    }

    @Test
    void onlyReadPermissionsAndPatientExportSurviveALapse() {
        PlanSnapshot lapsedMax = new PlanSnapshot(ClinicPlanCode.MAX, PlanStatus.LAPSED, 0, 0);

        for (StaffPermission permission : StaffPermission.values()) {
            boolean readOnly = permission.name().startsWith("VIEW_") || permission == StaffPermission.EXPORT_PATIENTS;
            assertThat(lapsedMax.enables(permission))
                    .as(permission.name())
                    .isEqualTo(readOnly && lapsedMax.includes(permission));
        }
    }
}
