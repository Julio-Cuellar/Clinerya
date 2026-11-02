package com.jclinical.agenda.domain.service;

import com.jclinical.agenda.domain.model.WaitingListEntry;
import com.jclinical.agenda.domain.ports.out.PatientValidatorPort;
import com.jclinical.agenda.domain.ports.out.WaitingListRepositoryPort;
import com.jclinical.core.security.ClinicAccessDeniedException;
import com.jclinical.core.security.StaffPermission;
import com.jclinical.core.security.StaffPermissionCheckerPort;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WaitingListServiceTest {

    @Mock
    private WaitingListRepositoryPort waitingListRepository;
    @Mock
    private PatientValidatorPort patientValidator;
    @Mock
    private StaffPermissionCheckerPort permissionChecker;

    @InjectMocks
    private WaitingListService service;

    private final UUID clinicId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final UUID patientId = UUID.randomUUID();
    private final UUID entryId = UUID.randomUUID();

    private void allow() {
        when(permissionChecker.hasPermission(clinicId, userId, StaffPermission.MANAGE_WAITING_LIST)).thenReturn(true);
    }

    private WaitingListEntry entry() {
        return WaitingListEntry.builder().id(entryId).clinicId(clinicId).patientId(patientId)
                .status(WaitingListEntry.Status.WAITING).build();
    }

    // ---------- autorizacion ----------

    @Test
    void everyOperationRejectsUnauthenticatedUser() {
        LocalDate day = LocalDate.of(2026, 6, 1);

        assertThrows(ClinicAccessDeniedException.class, () -> service.addToWaitingList(
                clinicId, null, patientId, null, null, day, day, null, null));
        assertThrows(ClinicAccessDeniedException.class,
                () -> service.updateStatus(clinicId, entryId, null, WaitingListEntry.Status.NOTIFIED));
        assertThrows(ClinicAccessDeniedException.class, () -> service.listWaitingList(clinicId, null, true));
        assertThrows(ClinicAccessDeniedException.class, () -> service.removeFromWaitingList(clinicId, entryId, null));

        verifyNoInteractions(waitingListRepository, patientValidator, permissionChecker);
    }

    @Test
    void everyOperationRejectsUserWithoutPermission() {
        when(permissionChecker.hasPermission(clinicId, userId, StaffPermission.MANAGE_WAITING_LIST)).thenReturn(false);
        LocalDate day = LocalDate.of(2026, 6, 1);

        assertThrows(ClinicAccessDeniedException.class, () -> service.addToWaitingList(
                clinicId, userId, patientId, null, null, day, day, null, null));
        assertThrows(ClinicAccessDeniedException.class,
                () -> service.updateStatus(clinicId, entryId, userId, WaitingListEntry.Status.CANCELLED));
        assertThrows(ClinicAccessDeniedException.class, () -> service.listWaitingList(clinicId, userId, false));
        assertThrows(ClinicAccessDeniedException.class, () -> service.removeFromWaitingList(clinicId, entryId, userId));

        verifyNoInteractions(waitingListRepository, patientValidator);
    }

    // ---------- addToWaitingList ----------

    @Test
    void addRejectsPatientOutsideClinic() {
        allow();
        when(patientValidator.existsByIdAndClinicId(patientId, clinicId)).thenReturn(false);

        assertThrows(IllegalArgumentException.class, () -> service.addToWaitingList(
                clinicId, userId, patientId, null, null, null, null, "MORNING", null));

        verify(waitingListRepository, never()).save(any());
    }

    @Test
    void addCreatesWaitingEntryWithPreferences() {
        allow();
        when(patientValidator.existsByIdAndClinicId(patientId, clinicId)).thenReturn(true);
        when(waitingListRepository.save(any(WaitingListEntry.class))).thenAnswer(inv -> inv.getArgument(0));
        UUID doctorId = UUID.randomUUID();
        UUID roomId = UUID.randomUUID();
        LocalDate from = LocalDate.of(2026, 6, 1);
        LocalDate to = LocalDate.of(2026, 6, 15);

        WaitingListEntry saved = service.addToWaitingList(
                clinicId, userId, patientId, doctorId, roomId, from, to, "AFTERNOON", "Prefiere tarde");

        assertNotNull(saved.getId());
        assertEquals(clinicId, saved.getClinicId());
        assertEquals(patientId, saved.getPatientId());
        assertEquals(doctorId, saved.getDoctorStaffId());
        assertEquals(roomId, saved.getRoomId());
        assertEquals(from, saved.getPreferredDateFrom());
        assertEquals(to, saved.getPreferredDateTo());
        assertEquals("AFTERNOON", saved.getPreferredTimeRange());
        assertEquals("Prefiere tarde", saved.getNotes());
        assertEquals(WaitingListEntry.Status.WAITING, saved.getStatus());
        assertNotNull(saved.getCreatedAt());
    }

    @Test
    void addDefaultsTimeRangeToAnyWhenNotProvided() {
        allow();
        when(patientValidator.existsByIdAndClinicId(patientId, clinicId)).thenReturn(true);
        when(waitingListRepository.save(any(WaitingListEntry.class))).thenAnswer(inv -> inv.getArgument(0));

        WaitingListEntry saved = service.addToWaitingList(
                clinicId, userId, patientId, null, null, null, null, null, null);

        assertEquals("ANY", saved.getPreferredTimeRange());
    }

    // ---------- updateStatus ----------

    @Test
    void updateStatusFailsWhenEntryDoesNotExist() {
        allow();
        when(waitingListRepository.findByIdAndClinicId(entryId, clinicId)).thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class,
                () -> service.updateStatus(clinicId, entryId, userId, WaitingListEntry.Status.NOTIFIED));

        verify(waitingListRepository, never()).save(any());
    }

    @Test
    void updateStatusChangesStatusAndPersists() {
        allow();
        WaitingListEntry entry = entry();
        when(waitingListRepository.findByIdAndClinicId(entryId, clinicId)).thenReturn(Optional.of(entry));
        when(waitingListRepository.save(entry)).thenReturn(entry);

        WaitingListEntry updated = service.updateStatus(clinicId, entryId, userId, WaitingListEntry.Status.SCHEDULED);

        assertEquals(WaitingListEntry.Status.SCHEDULED, updated.getStatus());
        assertNotNull(updated.getUpdatedAt());
    }

    // ---------- listWaitingList ----------

    @Test
    void listOnlyWaitingFiltersByWaitingStatus() {
        allow();
        List<WaitingListEntry> waiting = List.of(entry());
        when(waitingListRepository.findByClinicIdAndStatus(clinicId, WaitingListEntry.Status.WAITING)).thenReturn(waiting);

        assertSame(waiting, service.listWaitingList(clinicId, userId, true));
        verify(waitingListRepository, never()).findByClinicId(any());
    }

    @Test
    void listAllReturnsEveryEntryOfTheClinic() {
        allow();
        List<WaitingListEntry> all = List.of(entry(), entry());
        when(waitingListRepository.findByClinicId(clinicId)).thenReturn(all);

        assertSame(all, service.listWaitingList(clinicId, userId, false));
    }

    // ---------- removeFromWaitingList ----------

    @Test
    void removeFailsWhenEntryDoesNotExist() {
        allow();
        when(waitingListRepository.findByIdAndClinicId(entryId, clinicId)).thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class, () -> service.removeFromWaitingList(clinicId, entryId, userId));

        verify(waitingListRepository, never()).delete(any());
    }

    @Test
    void removeDeletesTheEntry() {
        allow();
        WaitingListEntry entry = entry();
        when(waitingListRepository.findByIdAndClinicId(entryId, clinicId)).thenReturn(Optional.of(entry));

        service.removeFromWaitingList(clinicId, entryId, userId);

        verify(waitingListRepository).delete(entry);
    }
}
