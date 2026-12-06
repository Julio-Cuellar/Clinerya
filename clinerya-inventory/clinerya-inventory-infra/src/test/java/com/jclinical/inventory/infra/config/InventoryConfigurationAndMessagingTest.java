package com.jclinical.inventory.infra.config;

import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.core.events.MaterialReservationReleasedEvent;
import com.jclinical.core.events.MaterialReservationRequestedEvent;
import com.jclinical.inventory.domain.model.InventoryBatch;
import com.jclinical.inventory.domain.model.InventoryMovement;
import com.jclinical.inventory.domain.model.Material;
import com.jclinical.inventory.domain.model.MaterialReservation;
import com.jclinical.inventory.domain.model.MovementType;
import com.jclinical.inventory.domain.ports.in.ManageMaterialReservationUseCase;
import com.jclinical.inventory.domain.ports.out.InventoryBatchRepositoryPort;
import com.jclinical.inventory.domain.ports.out.InventoryMovementRepositoryPort;
import com.jclinical.inventory.domain.ports.out.MaterialRepositoryPort;
import com.jclinical.inventory.domain.ports.out.MaterialReservationQueryPort;
import com.jclinical.inventory.domain.ports.out.MaterialReservationRepositoryPort;
import com.jclinical.inventory.domain.ports.out.PurchaseOrderRepositoryPort;
import com.jclinical.inventory.domain.ports.out.PurchaseReceiptRepositoryPort;
import com.jclinical.inventory.domain.ports.out.SupplierMaterialRepositoryPort;
import com.jclinical.inventory.domain.ports.out.SupplierRepositoryPort;
import com.jclinical.inventory.infra.adapters.in.messaging.MaterialReservationEventListener;
import com.jclinical.inventory.infra.adapters.out.persistence.InventoryBatchEntity;
import com.jclinical.inventory.infra.adapters.out.persistence.InventoryMovementEntity;
import com.jclinical.inventory.infra.adapters.out.persistence.MaterialEntity;
import com.jclinical.inventory.infra.adapters.out.persistence.MaterialReservationEntity;
import com.jclinical.core.security.StaffPermissionCheckerPort;
import com.jclinical.core.events.DomainEventPublisherPort;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class InventoryConfigurationAndMessagingTest {

    @Test
    void domainConfigurationCreatesServicesAndMapsDomainObjectsBothWays() {
        InventoryDomainConfig config = new InventoryDomainConfig();
        MaterialRepositoryPort materials = mock(MaterialRepositoryPort.class);
        InventoryMovementRepositoryPort movements = mock(InventoryMovementRepositoryPort.class);
        InventoryBatchRepositoryPort batches = mock(InventoryBatchRepositoryPort.class);
        MaterialReservationRepositoryPort reservations = mock(MaterialReservationRepositoryPort.class);
        MaterialReservationQueryPort reservationQuery = mock(MaterialReservationQueryPort.class);
        SupplierRepositoryPort suppliers = mock(SupplierRepositoryPort.class);
        SupplierMaterialRepositoryPort supplierMaterials = mock(SupplierMaterialRepositoryPort.class);
        PurchaseOrderRepositoryPort orders = mock(PurchaseOrderRepositoryPort.class);
        PurchaseReceiptRepositoryPort receipts = mock(PurchaseReceiptRepositoryPort.class);
        DomainEventPublisherPort publisher = mock(DomainEventPublisherPort.class);
        StaffPermissionCheckerPort permissions = mock(StaffPermissionCheckerPort.class);

        assertNotNull(config.materialService(materials, permissions));
        var movementService = config.inventoryMovementService(materials, movements, batches, publisher, permissions);
        assertNotNull(movementService);
        assertNotNull(config.materialReservationService(materials, reservations, reservationQuery, permissions));
        assertNotNull(config.purchasingService(suppliers, supplierMaterials, orders, receipts, materials,
                movementService, publisher, permissions));

        UUID id = UUID.randomUUID();
        UUID clinicId = UUID.randomUUID();
        LocalDateTime now = LocalDateTime.now();
        Material material = Material.builder().id(id).clinicId(clinicId).name("Guantes").currentStock(bd("8")).build();
        var materialMapper = config.materialMapper();
        MaterialEntity materialEntity = materialMapper.toEntity(material);
        assertEquals(id, materialEntity.getId());
        assertEquals("Guantes", materialMapper.toDomain(materialEntity).getName());
        assertNull(materialMapper.toEntity(null));
        assertNull(materialMapper.toDomain(null));

        MaterialReservation reservation = MaterialReservation.builder().id(id).clinicId(clinicId)
                .appointmentId(UUID.randomUUID()).materialId(UUID.randomUUID()).materialName("Guantes")
                .quantity(bd("2")).createdAt(now).build();
        var reservationMapper = config.materialReservationMapper();
        MaterialReservationEntity reservationEntity = reservationMapper.toEntity(reservation);
        assertEquals(reservation.getAppointmentId(), reservationMapper.toDomain(reservationEntity).getAppointmentId());
        assertNull(reservationMapper.toEntity(null));
        assertNull(reservationMapper.toDomain(null));

        InventoryMovement movement = InventoryMovement.builder().id(id).clinicId(clinicId).materialId(UUID.randomUUID())
                .type(MovementType.PURCHASE_ENTRY).quantity(bd("3")).movementDate(now).build();
        var movementMapper = config.inventoryMovementMapper();
        InventoryMovementEntity movementEntity = movementMapper.toEntity(movement);
        assertEquals(movement.getType(), movementMapper.toDomain(movementEntity).getType());
        assertNull(movementMapper.toEntity(null));
        assertNull(movementMapper.toDomain(null));

        InventoryBatch batch = InventoryBatch.builder().id(id).clinicId(clinicId).materialId(UUID.randomUUID())
                .lotNumber("L-1").expirationDate(LocalDate.now().plusDays(2)).remainingQuantity(bd("2")).build();
        var batchMapper = config.inventoryBatchMapper();
        InventoryBatchEntity batchEntity = batchMapper.toEntity(batch);
        assertEquals("L-1", batchMapper.toDomain(batchEntity).getLotNumber());
        assertNull(batchMapper.toEntity(null));
        assertNull(batchMapper.toDomain(null));
    }

    @Test
    void rabbitConfigurationDeclaresDurableQueuesAndRoutingBindings() {
        InventoryRabbitConfig config = new InventoryRabbitConfig();
        Queue requested = config.materialReservationRequestedQueue();
        Queue released = config.materialReservationReleasedQueue();
        Queue deadLetter = config.inventoryDeadLetterQueue();

        assertEquals(InventoryRabbitConfig.RESERVATION_REQUESTED_QUEUE, requested.getName());
        assertEquals(InventoryRabbitConfig.RESERVATION_RELEASED_QUEUE, released.getName());
        assertEquals(InventoryRabbitConfig.DEAD_LETTER_QUEUE, deadLetter.getName());
        assertEquals(DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE,
                requested.getArguments().get("x-dead-letter-exchange"));
        assertEquals(DomainEventRoutingKeys.MATERIAL_RESERVATION_RELEASED,
                released.getArguments().get("x-dead-letter-routing-key"));

        TopicExchange events = new TopicExchange("domain.events");
        DirectExchange deadLetterExchange = new DirectExchange(DomainEventRoutingKeys.DEAD_LETTER_EXCHANGE);
        assertBinding(config.materialReservationRequestedBinding(requested, events),
                DomainEventRoutingKeys.MATERIAL_RESERVATION_REQUESTED);
        assertBinding(config.materialReservationReleasedBinding(released, events),
                DomainEventRoutingKeys.MATERIAL_RESERVATION_RELEASED);
        assertBinding(config.inventoryDeadLetterRequestedBinding(deadLetter, deadLetterExchange),
                DomainEventRoutingKeys.MATERIAL_RESERVATION_REQUESTED);
        assertBinding(config.inventoryDeadLetterReleasedBinding(deadLetter, deadLetterExchange),
                DomainEventRoutingKeys.MATERIAL_RESERVATION_RELEASED);
    }

    @Test
    void reservationEventListenerForwardsRequestLinesAndReleaseEvents() {
        ManageMaterialReservationUseCase reservations = mock(ManageMaterialReservationUseCase.class);
        MaterialReservationEventListener listener = new MaterialReservationEventListener(reservations);
        UUID clinicId = UUID.randomUUID();
        UUID appointmentId = UUID.randomUUID();
        UUID materialId = UUID.randomUUID();
        var eventLine = new MaterialReservationRequestedEvent.ReservationLine(materialId, "Guantes", bd("2"));
        listener.onReservationRequested(new MaterialReservationRequestedEvent(UUID.randomUUID(), clinicId, appointmentId,
                null, null, LocalDateTime.now(), List.of(eventLine)));
        listener.onReservationReleased(new MaterialReservationReleasedEvent(UUID.randomUUID(), clinicId, appointmentId,
                LocalDateTime.now()));

        verify(reservations).reserveForAppointment(clinicId, appointmentId,
                List.of(new ManageMaterialReservationUseCase.ReservationLineCommand(materialId, "Guantes", bd("2"))));
        verify(reservations).releaseForAppointment(clinicId, appointmentId);
    }

    private void assertBinding(Binding binding, String routingKey) {
        assertEquals(routingKey, binding.getRoutingKey());
    }

    private BigDecimal bd(String value) {
        return new BigDecimal(value);
    }
}
