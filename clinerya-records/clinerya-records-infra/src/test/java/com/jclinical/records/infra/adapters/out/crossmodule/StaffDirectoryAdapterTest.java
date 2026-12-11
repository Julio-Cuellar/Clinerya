package com.jclinical.records.infra.adapters.out.crossmodule;

import com.jclinical.staff.domain.ports.in.ManageClinicStaffUseCase;
import com.jclinical.staff.domain.ports.in.ManageClinicStaffUseCase.StaffSummary;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class StaffDirectoryAdapterTest {

    @Mock private ManageClinicStaffUseCase clinicStaffUseCase;
    @InjectMocks private StaffDirectoryAdapter adapter;

    private final UUID staffId = UUID.randomUUID();
    private final UUID clinicId = UUID.randomUUID();

    @Test
    void isActiveStaffIsTrueWhenTheClinicHasThatActiveStaffMember() {
        when(clinicStaffUseCase.getActiveStaffById(staffId, clinicId))
                .thenReturn(Optional.of(mock(StaffSummary.class)));

        assertThat(adapter.isActiveStaff(staffId, clinicId)).isTrue();
    }

    @Test
    void isActiveStaffIsFalseWhenStaffIsMissingOrInactive() {
        when(clinicStaffUseCase.getActiveStaffById(staffId, clinicId)).thenReturn(Optional.empty());

        assertThat(adapter.isActiveStaff(staffId, clinicId)).isFalse();
    }

    @Test
    void isActiveStaffIsFalseForNullIdsWithoutQuerying() {
        assertThat(adapter.isActiveStaff(null, clinicId)).isFalse();
        assertThat(adapter.isActiveStaff(staffId, null)).isFalse();
        verifyNoInteractions(clinicStaffUseCase);
    }
}
