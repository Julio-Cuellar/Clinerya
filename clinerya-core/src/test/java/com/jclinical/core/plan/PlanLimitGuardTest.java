package com.jclinical.core.plan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PlanLimitGuardTest {

    private static final long GIB = 1024L * 1024L * 1024L;

    private static Optional<PlanSnapshot> plan(ClinicPlanCode code, int extraUsers, long extraStorage) {
        return Optional.of(new PlanSnapshot(code, PlanStatus.ACTIVE, extraUsers, extraStorage));
    }

    @Test
    void userSeatIsAllowedUpToTheExactLimit() {
        assertThatCode(() -> PlanLimitGuard.requireUserSeat(plan(ClinicPlanCode.PLUS, 0, 0), 1)).doesNotThrowAnyException();
        assertThatThrownBy(() -> PlanLimitGuard.requireUserSeat(plan(ClinicPlanCode.PLUS, 0, 0), 2))
                .isInstanceOfSatisfying(PlanLimitExceededException.class, ex -> {
                    assertThat(ex.limitType()).isEqualTo(PlanLimitType.USERS);
                    assertThat(ex.limit()).isEqualTo(2);
                    assertThat(ex.current()).isEqualTo(2);
                });
    }

    @Test
    void extraUsersRaiseTheSeatLimit() {
        assertThatCode(() -> PlanLimitGuard.requireUserSeat(plan(ClinicPlanCode.PLUS, 3, 0), 4)).doesNotThrowAnyException();
        assertThatThrownBy(() -> PlanLimitGuard.requireUserSeat(plan(ClinicPlanCode.PLUS, 3, 0), 5))
                .isInstanceOf(PlanLimitExceededException.class);
    }

    @Test
    void usageAboveTheLimitOnlyBlocksNewSeats() {
        assertThatThrownBy(() -> PlanLimitGuard.requireUserSeat(plan(ClinicPlanCode.PLUS, 0, 0), 7))
                .isInstanceOf(PlanLimitExceededException.class);
    }

    @Test
    void roomLimitFollowsThePlanAndMaxIsUnlimited() {
        assertThatThrownBy(() -> PlanLimitGuard.requireRoom(plan(ClinicPlanCode.PLUS, 0, 0), 1))
                .isInstanceOfSatisfying(PlanLimitExceededException.class,
                        ex -> assertThat(ex.limitType()).isEqualTo(PlanLimitType.ROOMS));
        assertThatCode(() -> PlanLimitGuard.requireRoom(plan(ClinicPlanCode.PRO, 0, 0), 2)).doesNotThrowAnyException();
        assertThatThrownBy(() -> PlanLimitGuard.requireRoom(plan(ClinicPlanCode.PRO, 0, 0), 3))
                .isInstanceOf(PlanLimitExceededException.class);
        assertThatCode(() -> PlanLimitGuard.requireRoom(plan(ClinicPlanCode.MAX, 0, 0), 500)).doesNotThrowAnyException();
    }

    @Test
    void storageIsAllowedUpToTheExactLimitIncludingExtras() {
        assertThatCode(() -> PlanLimitGuard.requireStorage(plan(ClinicPlanCode.PLUS, 0, 0), 10 * GIB - 100, 100))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> PlanLimitGuard.requireStorage(plan(ClinicPlanCode.PLUS, 0, 0), 10 * GIB - 100, 101))
                .isInstanceOfSatisfying(PlanLimitExceededException.class, ex -> {
                    assertThat(ex.limitType()).isEqualTo(PlanLimitType.STORAGE);
                    assertThat(ex.limit()).isEqualTo(10 * GIB);
                });
        assertThatCode(() -> PlanLimitGuard.requireStorage(plan(ClinicPlanCode.PLUS, 0, 20 * GIB), 25 * GIB, 1))
                .doesNotThrowAnyException();
    }

    @Test
    void maxIsCappedAtFiveHundredGibAndExtrasRaiseTheCap() {
        assertThatCode(() -> PlanLimitGuard.requireStorage(plan(ClinicPlanCode.MAX, 0, 0), 500 * GIB - 100, 100))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> PlanLimitGuard.requireStorage(plan(ClinicPlanCode.MAX, 0, 0), 500 * GIB - 100, 101))
                .isInstanceOfSatisfying(PlanLimitExceededException.class, ex -> {
                    assertThat(ex.limitType()).isEqualTo(PlanLimitType.STORAGE);
                    assertThat(ex.limit()).isEqualTo(500 * GIB);
                });
        assertThatCode(() -> PlanLimitGuard.requireStorage(plan(ClinicPlanCode.MAX, 0, 100 * GIB), 550 * GIB, 1))
                .doesNotThrowAnyException();
        assertThat(PlanLimitGuard.hasStorageCap(plan(ClinicPlanCode.MAX, 0, 0))).isTrue();
        assertThat(PlanLimitGuard.hasStorageCap(plan(ClinicPlanCode.PLUS, 0, 0))).isTrue();
    }

    @Test
    void aClinicWithoutPlanCannotAddAnything() {
        assertThatThrownBy(() -> PlanLimitGuard.requireUserSeat(Optional.empty(), 0))
                .isInstanceOf(PlanLimitExceededException.class);
        assertThatThrownBy(() -> PlanLimitGuard.requireRoom(Optional.empty(), 0))
                .isInstanceOf(PlanLimitExceededException.class);
        assertThatThrownBy(() -> PlanLimitGuard.requireStorage(Optional.empty(), 0, 1))
                .isInstanceOf(PlanLimitExceededException.class);
        assertThat(PlanLimitGuard.hasStorageCap(Optional.empty())).isTrue();
    }

    @Test
    void entitlementPortFailsClosedWhenItThrows() {
        ClinicPlanEntitlementPort broken = clinicId -> {
            throw new IllegalStateException("caido");
        };
        ClinicPlanEntitlementPort healthy = clinicId -> plan(ClinicPlanCode.PRO, 0, 0);

        assertThat(broken.findPlanOrEmpty(UUID.randomUUID())).isEmpty();
        assertThat(healthy.findPlanOrEmpty(UUID.randomUUID())).isPresent();
    }

    @Test
    void aLapsedPlanIsReadOnlyForEveryWrite() {
        Optional<PlanSnapshot> lapsed = Optional.of(new PlanSnapshot(ClinicPlanCode.MAX, PlanStatus.LAPSED, 0, 0));

        assertThatThrownBy(() -> PlanLimitGuard.requireWritable(lapsed)).isInstanceOf(PlanReadOnlyException.class);
    }

    @Test
    void activeGraceAndMissingPlansAreNotBlockedByTheReadOnlyGuard() {
        for (PlanStatus status : new PlanStatus[] {PlanStatus.ACTIVE, PlanStatus.GRACE}) {
            Optional<PlanSnapshot> open = Optional.of(new PlanSnapshot(ClinicPlanCode.PLUS, status, 0, 0));
            assertThatCode(() -> PlanLimitGuard.requireWritable(open)).doesNotThrowAnyException();
        }
        // Sin plan decide la capa de permisos (falla cerrada): este guard solo habla del vencimiento.
        assertThatCode(() -> PlanLimitGuard.requireWritable(Optional.empty())).doesNotThrowAnyException();
    }
}
