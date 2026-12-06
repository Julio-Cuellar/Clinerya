package com.jclinical.inventory.infra.adapters.out.persistence;

import com.jclinical.inventory.domain.model.InventoryMovement;
import com.jclinical.inventory.domain.model.MaterialReservation;
import com.jclinical.inventory.domain.model.MaterialReservationDetail;
import com.jclinical.inventory.domain.model.MaterialReservationStatus;
import com.jclinical.inventory.domain.model.MovementType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InventorySqlAdaptersTest {
    @Mock SpringDataInventoryMovementRepository movementRows;
    @Mock InventoryMovementMapper movementMapper;
    @Mock SpringDataMaterialReservationRepository reservationRows;
    @Mock MaterialReservationMapper reservationMapper;
    @Mock JdbcTemplate jdbc;

    @Test
    void movementRepositorySavesPagesByMaterialAndClinicAndFindsReferences() {
        SqlInventoryMovementRepository repository = new SqlInventoryMovementRepository(movementRows, movementMapper);
        UUID clinicId = UUID.randomUUID();
        UUID materialId = UUID.randomUUID();
        UUID refId = UUID.randomUUID();
        InventoryMovement domain = InventoryMovement.builder().id(UUID.randomUUID()).clinicId(clinicId)
                .materialId(materialId).type(MovementType.SALE_EXIT).build();
        InventoryMovementEntity entity = new InventoryMovementEntity();
        Page<InventoryMovementEntity> page = org.mockito.Mockito.mock(Page.class);
        when(movementMapper.toEntity(domain)).thenReturn(entity);
        when(movementRows.save(entity)).thenReturn(entity);
        when(movementMapper.toDomain(entity)).thenReturn(domain);
        assertSame(domain, repository.save(domain));

        when(page.stream()).thenAnswer(invocation -> Stream.of(entity));
        when(movementRows.findByMaterialIdAndClinicIdOrderByMovementDateDescCreatedAtDesc(eq(materialId), eq(clinicId), any()))
                .thenReturn(page);
        when(movementRows.findByClinicIdOrderByMovementDateDescCreatedAtDesc(eq(clinicId), any())).thenReturn(page);
        assertEquals(List.of(domain), repository.findByMaterialIdAndClinicId(materialId, clinicId, 2, 7));
        assertEquals(List.of(domain), repository.findByClinicId(clinicId, 1, 4));
        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(movementRows).findByMaterialIdAndClinicIdOrderByMovementDateDescCreatedAtDesc(
                eq(materialId), eq(clinicId), pageable.capture());
        assertEquals(2, pageable.getValue().getPageNumber());
        assertEquals(7, pageable.getValue().getPageSize());

        when(movementRows.findByTypeAndReferenceTypeAndReferenceIdAndMaterialId(
                MovementType.SALE_EXIT, "VISIT", refId, materialId)).thenReturn(Optional.of(entity));
        when(movementRows.findByTypeAndReferenceTypeAndReferenceIdAndMaterialId(
                MovementType.PURCHASE_ENTRY, "ORDER", refId, materialId)).thenReturn(Optional.empty());
        assertEquals(Optional.of(domain), repository.findByReferenceAndMaterial(
                MovementType.SALE_EXIT, "VISIT", refId, materialId));
        assertTrue(repository.findByReferenceAndMaterial(
                MovementType.PURCHASE_ENTRY, "ORDER", refId, materialId).isEmpty());
    }

    @Test
    void reservationRepositoryMapsSaveLookupAndAppointmentQueries() {
        SqlMaterialReservationRepository repository = new SqlMaterialReservationRepository(reservationRows, reservationMapper);
        UUID appointmentId = UUID.randomUUID();
        UUID materialId = UUID.randomUUID();
        MaterialReservation domain = MaterialReservation.builder().id(UUID.randomUUID()).appointmentId(appointmentId)
                .materialId(materialId).materialName("Guantes").quantity(new BigDecimal("2")).build();
        MaterialReservationEntity entity = new MaterialReservationEntity();
        when(reservationMapper.toEntity(domain)).thenReturn(entity);
        when(reservationRows.save(entity)).thenReturn(entity);
        when(reservationMapper.toDomain(entity)).thenReturn(domain);
        when(reservationRows.existsByAppointmentIdAndMaterialId(appointmentId, materialId)).thenReturn(true);
        when(reservationRows.findByAppointmentId(appointmentId)).thenReturn(List.of(entity));

        assertSame(domain, repository.save(domain));
        assertTrue(repository.existsByAppointmentIdAndMaterialId(appointmentId, materialId));
        assertEquals(List.of(domain), repository.findByAppointmentId(appointmentId));
        when(reservationRows.existsByAppointmentIdAndMaterialId(appointmentId, materialId)).thenReturn(false);
        assertFalse(repository.existsByAppointmentIdAndMaterialId(appointmentId, materialId));
    }

    @Test
    void activeReservationQueryMapsJdbcRowsIntoReservationDetails() throws Exception {
        SqlMaterialReservationQuery query = new SqlMaterialReservationQuery(jdbc);
        UUID clinicId = UUID.randomUUID();
        UUID reservationId = UUID.randomUUID();
        UUID appointmentId = UUID.randomUUID();
        UUID patientId = UUID.randomUUID();
        UUID materialId = UUID.randomUUID();
        LocalDateTime scheduledStart = LocalDateTime.of(2026, 3, 4, 10, 0);
        LocalDateTime createdAt = LocalDateTime.of(2026, 3, 1, 8, 0);
        ResultSet row = org.mockito.Mockito.mock(ResultSet.class);
        when(row.getObject("reservation_id", UUID.class)).thenReturn(reservationId);
        when(row.getObject("appointment_id", UUID.class)).thenReturn(appointmentId);
        when(row.getObject("patient_id", UUID.class)).thenReturn(patientId);
        when(row.getString("patient_name")).thenReturn("Paciente Ejemplo");
        when(row.getString("treatment_name")).thenReturn("Limpieza");
        when(row.getTimestamp("scheduled_start")).thenReturn(Timestamp.valueOf(scheduledStart));
        when(row.getObject("material_id", UUID.class)).thenReturn(materialId);
        when(row.getString("material_name")).thenReturn("Guantes");
        when(row.getString("unit_of_measure")).thenReturn("pieza");
        when(row.getBigDecimal("quantity")).thenReturn(new BigDecimal("2"));
        when(row.getBigDecimal("current_stock")).thenReturn(new BigDecimal("8"));
        when(row.getBigDecimal("total_reserved_quantity")).thenReturn(new BigDecimal("2"));
        when(row.getBigDecimal("available_quantity")).thenReturn(new BigDecimal("6"));
        when(row.getString("status")).thenReturn("RESERVED");
        when(row.getTimestamp("created_at")).thenReturn(Timestamp.valueOf(createdAt));
        when(jdbc.query(anyString(), any(RowMapper.class), eq(clinicId))).thenAnswer(invocation -> {
            RowMapper<MaterialReservationDetail> mapper = invocation.getArgument(1);
            return List.of(mapper.mapRow(row, 0));
        });

        MaterialReservationDetail detail = query.findActiveByClinicId(clinicId).get(0);

        assertEquals(reservationId, detail.reservationId());
        assertEquals(appointmentId, detail.appointmentId());
        assertEquals(patientId, detail.patientId());
        assertEquals("Paciente Ejemplo", detail.patientName());
        assertEquals("Limpieza", detail.treatmentName());
        assertEquals(scheduledStart, detail.scheduledStart());
        assertEquals(materialId, detail.materialId());
        assertEquals("Guantes", detail.materialName());
        assertEquals(new BigDecimal("6"), detail.availableQuantity());
        assertEquals(MaterialReservationStatus.RESERVED, detail.status());
        assertEquals(createdAt, detail.createdAt());
    }
}
