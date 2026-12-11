package com.jclinical.inventory.domain.service;

import com.jclinical.core.events.DomainEventPublisherPort;
import com.jclinical.core.security.StaffPermission;
import com.jclinical.core.security.StaffPermissionCheckerPort;
import com.jclinical.inventory.domain.model.Material;
import com.jclinical.inventory.domain.model.MovementType;
import com.jclinical.inventory.domain.ports.in.ManageInventoryMovementUseCase.RegisterMovementCommand;
import com.jclinical.inventory.domain.ports.out.InventoryBatchRepositoryPort;
import com.jclinical.inventory.domain.ports.out.InventoryMovementRepositoryPort;
import com.jclinical.inventory.domain.ports.out.MaterialRepositoryPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InventoryMovementValidationTest {

    private final MaterialRepositoryPort materialRepository = mock(MaterialRepositoryPort.class);
    private final InventoryMovementRepositoryPort movementRepository = mock(InventoryMovementRepositoryPort.class);
    private final InventoryBatchRepositoryPort batchRepository = mock(InventoryBatchRepositoryPort.class);
    private final DomainEventPublisherPort eventPublisher = mock(DomainEventPublisherPort.class);
    private final StaffPermissionCheckerPort permissionChecker = mock(StaffPermissionCheckerPort.class);
    private final InventoryMovementService service = new InventoryMovementService(
            materialRepository, movementRepository, batchRepository, eventPublisher, permissionChecker);
    private final UUID clinicId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final UUID materialId = UUID.randomUUID();

    @BeforeEach
    void preparaMaterialYPermiso() {
        when(permissionChecker.hasPermission(clinicId, userId, StaffPermission.MANAGE_INVENTORY_MOVEMENTS))
                .thenReturn(true);
        when(materialRepository.findByIdAndClinicIdForUpdate(materialId, clinicId))
                .thenReturn(Optional.of(Material.builder()
                        .id(materialId)
                        .clinicId(clinicId)
                        .name("Gasa")
                        .active(true)
                        .tracksBatches(true)
                        .currentStock(new BigDecimal("100"))
                        .reservedQuantity(BigDecimal.ZERO)
                        .unitCost(new BigDecimal("10"))
                        .build()));
        when(batchRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(movementRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void rechazaCantidadQueRebasariaLaPrecisionDeLasColumnasDeInventario() {
        assertMovimientoRechazado(comando(new BigDecimal("1000000000000000"), LocalDateTime.now(),
                "LOTE-PRUEBA", null, LocalDate.now().plusDays(30)),
                "La cantidad no puede exceder 999999999999.9999 ni tener más de cuatro decimales.");
    }

    @Test
    void rechazaCantidadConMasDeCuatroDecimales() {
        assertMovimientoRechazado(comando(new BigDecimal("1.00001"), LocalDateTime.now(),
                "LOTE-PRUEBA", null, LocalDate.now().plusDays(30)),
                "La cantidad no puede exceder 999999999999.9999 ni tener más de cuatro decimales.");
    }

    @Test
    void rechazaFechaDeMovimientoInverosimil() {
        assertMovimientoRechazado(comando(new BigDecimal("5"), LocalDateTime.of(2099, 1, 1, 0, 0),
                null, null, null));
    }

    @Test
    void rechazaLoteYNotasQueExcedenLaLongitudPermitida() {
        String textoDemasiadoLargo = "x".repeat(256);
        assertMovimientoRechazado(comando(new BigDecimal("5"), LocalDateTime.now(), textoDemasiadoLargo,
                null, null));
        assertMovimientoRechazado(comando(new BigDecimal("5"), LocalDateTime.now(), null,
                "n".repeat(1001), null));
    }

    @Test
    void rechazaFechaDeCaducidadAnteriorAlMovimiento() {
        assertMovimientoRechazado(comando(new BigDecimal("5"), LocalDateTime.now(), null, null,
                LocalDate.now().minusDays(1)));
    }

    private void assertMovimientoRechazado(RegisterMovementCommand command) {
        assertMovimientoRechazado(command, null);
    }

    private void assertMovimientoRechazado(RegisterMovementCommand command, String expectedMessage) {
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> service.registerPurchaseEntry(userId, clinicId, materialId, command));
        if (expectedMessage != null) {
            assertEquals(expectedMessage, exception.getMessage());
        }
        verify(movementRepository, never()).save(any());
    }

    private RegisterMovementCommand comando(BigDecimal cantidad, LocalDateTime fechaMovimiento, String lote,
                                             String notas, LocalDate fechaCaducidad) {
        return new RegisterMovementCommand(MovementType.PURCHASE_ENTRY, cantidad, null, fechaMovimiento,
                notas, lote, fechaCaducidad, null);
    }
}
