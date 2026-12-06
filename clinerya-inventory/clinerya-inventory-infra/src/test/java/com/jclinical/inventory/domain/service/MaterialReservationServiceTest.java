package com.jclinical.inventory.domain.service;

import com.jclinical.inventory.domain.model.MaterialReservationDetail;
import com.jclinical.inventory.domain.model.Material;
import com.jclinical.inventory.domain.model.MaterialReservation;
import com.jclinical.inventory.domain.model.MaterialReservationStatus;
import com.jclinical.inventory.domain.ports.in.ManageMaterialReservationUseCase.ReservationLineCommand;
import com.jclinical.inventory.domain.ports.out.MaterialRepositoryPort;
import com.jclinical.inventory.domain.ports.out.MaterialReservationQueryPort;
import com.jclinical.inventory.domain.ports.out.MaterialReservationRepositoryPort;
import com.jclinical.core.security.StaffPermissionCheckerPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import com.jclinical.core.security.ClinicAccessDeniedException;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MaterialReservationServiceTest {

    @Mock
    private MaterialRepositoryPort materialRepository;
    @Mock
    private MaterialReservationRepositoryPort reservationRepository;
    @Mock
    private MaterialReservationQueryPort reservationQuery;

    private final UUID actingUserId = UUID.randomUUID();
    private final StaffPermissionCheckerPort permissionChecker = (clinicId, userId, permission) -> true;

    private MaterialReservationService service;

    @BeforeEach
    void setUp() {
        service = new MaterialReservationService(
                materialRepository, reservationRepository, reservationQuery, permissionChecker);
    }

    @Test
    void listsActiveReservationsWithPatientAndTreatmentDestination() {
        UUID clinicId = UUID.randomUUID();
        MaterialReservationDetail reservation = new MaterialReservationDetail(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                "Mariana Torres Vega",
                "Endodoncia molar",
                LocalDateTime.of(2026, 7, 14, 12, 0),
                UUID.randomUUID(),
                "Lidocaina 2% con epinefrina",
                "cartucho",
                new BigDecimal("2.0000"),
                new BigDecimal("98.0000"),
                new BigDecimal("2.0000"),
                new BigDecimal("96.0000"),
                MaterialReservationStatus.RESERVED,
                LocalDateTime.of(2026, 7, 10, 9, 0)
        );
        when(reservationQuery.findActiveByClinicId(clinicId)).thenReturn(List.of(reservation));

        List<MaterialReservationDetail> result = service.listActiveReservations(actingUserId, clinicId);

        assertThat(result).containsExactly(reservation);
        assertThat(result.getFirst().patientName()).isEqualTo("Mariana Torres Vega");
        assertThat(result.getFirst().treatmentName()).isEqualTo("Endodoncia molar");
        verify(reservationQuery).findActiveByClinicId(clinicId);
    }

    @Test
    void aggregatesValidLinesAndSkipsInvalidInactiveAndAlreadyReservedMaterials() {
        UUID clinicId = UUID.randomUUID();
        UUID appointmentId = UUID.randomUUID();
        UUID materialId = UUID.randomUUID();
        UUID inactiveId = UUID.randomUUID();
        Material material = Material.builder().id(materialId).name("Guantes").active(true)
                .currentStock(new BigDecimal("10")).reservedQuantity(BigDecimal.ZERO).build();
        Material inactive = Material.builder().id(inactiveId).name("Caducado").active(false).build();
        when(reservationRepository.existsByAppointmentIdAndMaterialId(appointmentId, materialId)).thenReturn(false);
        when(reservationRepository.existsByAppointmentIdAndMaterialId(appointmentId, inactiveId)).thenReturn(false);
        when(materialRepository.findByIdAndClinicIdForUpdate(materialId, clinicId)).thenReturn(Optional.of(material));
        when(materialRepository.findByIdAndClinicIdForUpdate(inactiveId, clinicId)).thenReturn(Optional.of(inactive));
        when(materialRepository.findByIdAndClinicIdForUpdate(org.mockito.ArgumentMatchers.argThat(id -> !id.equals(materialId) && !id.equals(inactiveId)), org.mockito.ArgumentMatchers.eq(clinicId)))
                .thenReturn(Optional.empty());
        List<ReservationLineCommand> lines = List.of(
                new ReservationLineCommand(materialId, "Guantes", new BigDecimal("2")),
                new ReservationLineCommand(materialId, "otro nombre", new BigDecimal("3")),
                new ReservationLineCommand(null, "sin material", BigDecimal.ONE),
                new ReservationLineCommand(UUID.randomUUID(), "sin cantidad", null),
                new ReservationLineCommand(UUID.randomUUID(), "cantidad invalida", BigDecimal.ZERO),
                new ReservationLineCommand(inactiveId, "Caducado", BigDecimal.ONE),
                new ReservationLineCommand(UUID.randomUUID(), "no existe", BigDecimal.ONE));

        service.reserveForAppointment(clinicId, appointmentId, lines);
        service.reserveForAppointment(clinicId, appointmentId, null);

        assertThat(material.getReservedQuantity()).isEqualByComparingTo("5");
        org.mockito.ArgumentCaptor<MaterialReservation> saved = org.mockito.ArgumentCaptor.forClass(MaterialReservation.class);
        verify(reservationRepository).save(saved.capture());
        assertThat(saved.getValue().getQuantity()).isEqualByComparingTo("5");
        assertThat(saved.getValue().getMaterialName()).isEqualTo("Guantes");
        verify(materialRepository).save(material);
        verify(materialRepository, never()).save(inactive);
    }

    @Test
    void releasesOnlyActiveReservationsAndClampsReservedQuantityAtZero() {
        UUID clinicId = UUID.randomUUID();
        UUID appointmentId = UUID.randomUUID();
        UUID materialId = UUID.randomUUID();
        Material material = Material.builder().id(materialId).name("Lidocaina").active(true)
                .currentStock(new BigDecimal("10")).reservedQuantity(BigDecimal.ONE).build();
        MaterialReservation active = MaterialReservation.builder().id(UUID.randomUUID()).appointmentId(appointmentId)
                .materialId(materialId).quantity(new BigDecimal("3")).status(MaterialReservationStatus.RESERVED).build();
        MaterialReservation released = MaterialReservation.builder().id(UUID.randomUUID()).appointmentId(appointmentId)
                .materialId(UUID.randomUUID()).quantity(BigDecimal.ONE).status(MaterialReservationStatus.RELEASED).build();
        MaterialReservation missingMaterial = MaterialReservation.builder().id(UUID.randomUUID()).appointmentId(appointmentId)
                .materialId(UUID.randomUUID()).quantity(BigDecimal.ONE).status(MaterialReservationStatus.RESERVED).build();
        when(reservationRepository.findByAppointmentId(appointmentId)).thenReturn(List.of(active, released, missingMaterial));
        when(materialRepository.findByIdAndClinicIdForUpdate(materialId, clinicId)).thenReturn(Optional.of(material));
        when(materialRepository.findByIdAndClinicIdForUpdate(missingMaterial.getMaterialId(), clinicId)).thenReturn(Optional.empty());

        service.releaseForAppointment(clinicId, appointmentId);

        assertThat(active.getStatus()).isEqualTo(MaterialReservationStatus.RELEASED);
        assertThat(active.getReleasedAt()).isNotNull();
        assertThat(released.getStatus()).isEqualTo(MaterialReservationStatus.RELEASED);
        assertThat(missingMaterial.getStatus()).isEqualTo(MaterialReservationStatus.RELEASED);
        assertThat(material.getReservedQuantity()).isEqualByComparingTo(BigDecimal.ZERO);
        verify(materialRepository).save(material);
        verify(reservationRepository).save(active);
        verify(reservationRepository, never()).save(released);
        verify(reservationRepository).save(missingMaterial);
    }

    @Test
    void requiresAuthenticatedUserWithInventoryPermissionToListReservations() {
        UUID clinicId = UUID.randomUUID();
        MaterialReservationService denied = new MaterialReservationService(
                materialRepository, reservationRepository, reservationQuery, (c, u, p) -> false);

        org.junit.jupiter.api.Assertions.assertThrows(ClinicAccessDeniedException.class,
                () -> service.listActiveReservations(null, clinicId));
        org.junit.jupiter.api.Assertions.assertThrows(ClinicAccessDeniedException.class,
                () -> denied.listActiveReservations(actingUserId, clinicId));
        verify(reservationQuery, never()).findActiveByClinicId(clinicId);
    }
}
