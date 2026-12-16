package com.jclinical.core.plan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jclinical.core.security.StaffPermission;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ClinicPlanCatalogTest {

    private static final long GIB = 1024L * 1024L * 1024L;

    @Test
    void catalogHasExactlyThreePlansInAscendingOrder() {
        assertThat(ClinicPlanCatalog.all())
                .extracting(ClinicPlanDefinition::code)
                .containsExactly(ClinicPlanCode.PLUS, ClinicPlanCode.PRO, ClinicPlanCode.MAX);
    }

    @Test
    void eachPlanIncludesEveryPermissionOfThePreviousOne() {
        Set<StaffPermission> plus = ClinicPlanCatalog.get(ClinicPlanCode.PLUS).permissions();
        Set<StaffPermission> pro = ClinicPlanCatalog.get(ClinicPlanCode.PRO).permissions();
        Set<StaffPermission> max = ClinicPlanCatalog.get(ClinicPlanCode.MAX).permissions();

        assertThat(pro).containsAll(plus).hasSizeGreaterThan(plus.size());
        assertThat(max).containsAll(pro).hasSizeGreaterThan(pro.size());
    }

    @Test
    void planSizesMatchTheApprovedMatrix() {
        assertThat(ClinicPlanCatalog.get(ClinicPlanCode.PLUS).permissions()).hasSize(52);
        assertThat(ClinicPlanCatalog.get(ClinicPlanCode.PRO).permissions()).hasSize(64);
        assertThat(ClinicPlanCatalog.get(ClinicPlanCode.MAX).permissions()).hasSize(70);
    }

    @Test
    void maxIncludesEveryExistingPermission() {
        assertThat(ClinicPlanCatalog.get(ClinicPlanCode.MAX).permissions())
                .containsExactlyInAnyOrder(StaffPermission.values());
    }

    @Test
    void everyPermissionHasExactlyOneMinimumPlan() {
        for (StaffPermission permission : StaffPermission.values()) {
            List<ClinicPlanCode> introducedIn = ClinicPlanCatalog.all().stream()
                    .filter(plan -> plan.permissions().contains(permission))
                    .filter(plan -> previous(plan.code()) == null
                            || !ClinicPlanCatalog.get(previous(plan.code())).permissions().contains(permission))
                    .map(ClinicPlanDefinition::code)
                    .toList();
            assertThat(introducedIn).as("plan que introduce %s", permission).hasSize(1);
            assertThat(ClinicPlanCatalog.minimumPlanFor(permission)).isEqualTo(introducedIn.get(0));
        }
    }

    @Test
    void recordTemplatesAndAccountingRecordingBelongToPlus() {
        assertThat(ClinicPlanCatalog.minimumPlanFor(StaffPermission.MANAGE_RECORD_TEMPLATES)).isEqualTo(ClinicPlanCode.PLUS);
        for (StaffPermission permission : EnumSet.of(
                StaffPermission.VIEW_ACCOUNTING,
                StaffPermission.VIEW_JOURNAL_ENTRIES,
                StaffPermission.CREATE_JOURNAL_ENTRIES,
                StaffPermission.VIEW_FINANCIAL_REPORTS)) {
            assertThat(ClinicPlanCatalog.minimumPlanFor(permission)).as(permission.name()).isEqualTo(ClinicPlanCode.PLUS);
        }
    }

    @Test
    void accountingManagementBelongsToProAndAdvancedReportsToMax() {
        assertThat(ClinicPlanCatalog.minimumPlanFor(StaffPermission.MANAGE_ACCOUNTING)).isEqualTo(ClinicPlanCode.PRO);
        assertThat(ClinicPlanCatalog.minimumPlanFor(StaffPermission.MANAGE_BANK_ACCOUNTS)).isEqualTo(ClinicPlanCode.PRO);
        assertThat(ClinicPlanCatalog.minimumPlanFor(StaffPermission.VIEW_ADVANCED_REPORTS)).isEqualTo(ClinicPlanCode.MAX);
        assertThat(ClinicPlanCatalog.minimumPlanFor(StaffPermission.MANAGE_PAYROLL)).isEqualTo(ClinicPlanCode.MAX);
        assertThat(ClinicPlanCatalog.minimumPlanFor(StaffPermission.MANAGE_CLINIC_BACKUPS)).isEqualTo(ClinicPlanCode.MAX);
    }

    @Test
    void chatbotBelongsToAllPlansAndCodiPaymentsStartAtPro() {
        assertThat(ClinicPlanCatalog.minimumPlanFor(StaffPermission.MANAGE_CHATBOT)).isEqualTo(ClinicPlanCode.PLUS);
        assertThat(ClinicPlanCatalog.minimumPlanFor(StaffPermission.MANAGE_CODI_PAYMENTS)).isEqualTo(ClinicPlanCode.PRO);
        assertThat(ClinicPlanCatalog.get(ClinicPlanCode.PLUS).includes(StaffPermission.MANAGE_CHATBOT)).isTrue();
        assertThat(ClinicPlanCatalog.get(ClinicPlanCode.PLUS).includes(StaffPermission.MANAGE_CODI_PAYMENTS)).isFalse();
        assertThat(ClinicPlanCatalog.get(ClinicPlanCode.PRO).includes(StaffPermission.MANAGE_CODI_PAYMENTS)).isTrue();
        assertThat(ClinicPlanCatalog.get(ClinicPlanCode.MAX).includes(StaffPermission.MANAGE_CODI_PAYMENTS)).isTrue();
    }

    @Test
    void userLimitsIncludeTwoFiveAndTenCollaboratorsBesidesTheOwner() {
        assertThat(ClinicPlanCatalog.get(ClinicPlanCode.PLUS).limits().includedUsers()).isEqualTo(2);
        assertThat(ClinicPlanCatalog.get(ClinicPlanCode.PRO).limits().includedUsers()).isEqualTo(5);
        assertThat(ClinicPlanCatalog.get(ClinicPlanCode.MAX).limits().includedUsers()).isEqualTo(10);
    }

    @Test
    void roomAndStorageLimitsFollowThePlan() {
        PlanLimits plus = ClinicPlanCatalog.get(ClinicPlanCode.PLUS).limits();
        PlanLimits pro = ClinicPlanCatalog.get(ClinicPlanCode.PRO).limits();
        PlanLimits max = ClinicPlanCatalog.get(ClinicPlanCode.MAX).limits();

        assertThat(plus.maxRooms()).isEqualTo(1);
        assertThat(pro.maxRooms()).isEqualTo(3);
        assertThat(max.maxRooms()).isNull();
        assertThat(max.unlimitedRooms()).isTrue();

        assertThat(plus.includedStorageBytes()).isEqualTo(10 * GIB);
        assertThat(pro.includedStorageBytes()).isEqualTo(20 * GIB);
        assertThat(max.includedStorageBytes()).isEqualTo(500 * GIB);
        assertThat(max.unlimitedStorage()).isFalse();
    }

    @Test
    void catalogPermissionSetsAreImmutable() {
        Set<StaffPermission> plus = ClinicPlanCatalog.get(ClinicPlanCode.PLUS).permissions();
        assertThatThrownBy(() -> plus.add(StaffPermission.MANAGE_PAYROLL))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void planFromTextAcceptsCodesCaseInsensitivelyAndRejectsUnknown() {
        assertThat(ClinicPlanCode.fromText("pro")).isEqualTo(ClinicPlanCode.PRO);
        assertThat(ClinicPlanCode.fromText(" MAX ")).isEqualTo(ClinicPlanCode.MAX);
        assertThatThrownBy(() -> ClinicPlanCode.fromText("esencial")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ClinicPlanCode.fromText(null)).isInstanceOf(IllegalArgumentException.class);
    }

    private static ClinicPlanCode previous(ClinicPlanCode code) {
        return switch (code) {
            case PLUS -> null;
            case PRO -> ClinicPlanCode.PLUS;
            case MAX -> ClinicPlanCode.PRO;
        };
    }
}
