package com.jclinical.treatments.infra.adapters.in.web;

import com.jclinical.treatments.domain.model.TreatmentCatalogItem;
import com.jclinical.treatments.domain.model.TreatmentCatalogMaterial;
import com.jclinical.treatments.domain.ports.in.ManageTreatmentCatalogUseCase;
import com.jclinical.treatments.domain.ports.in.ManageTreatmentCatalogUseCase.CreateCatalogItemCommand;
import com.jclinical.treatments.infra.adapters.in.web.dto.CatalogMaterialRequest;
import com.jclinical.treatments.infra.adapters.in.web.dto.CreateTreatmentCatalogItemRequest;
import com.jclinical.treatments.infra.adapters.in.web.dto.UpdateTreatmentCatalogItemRequest;
import com.jclinical.users.infra.security.CurrentUserResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TreatmentCatalogControllerTest {

    @Mock ManageTreatmentCatalogUseCase catalog;
    @Mock CurrentUserResolver currentUser;
    @InjectMocks TreatmentCatalogController controller;

    private final UUID clinicId = UUID.randomUUID();
    private final UUID actorId = UUID.randomUUID();
    private final UUID itemId = UUID.randomUUID();
    private final UUID materialId = UUID.randomUUID();
    private TreatmentCatalogItem item;

    @BeforeEach
    void setUp() {
        item = TreatmentCatalogItem.builder().id(itemId).clinicId(clinicId).name("Cleaning")
                .category("PREVENTIVE").description("Routine cleaning").defaultPrice(new BigDecimal("500.00"))
                .estimatedDurationMinutes(45).active(true)
                .materials(List.of(TreatmentCatalogMaterial.builder().id(UUID.randomUUID()).materialId(materialId)
                        .materialName("Paste").typicalQuantity(new BigDecimal("2")).build()))
                .build();
        when(currentUser.getCurrentUserId()).thenReturn(actorId);
    }

    @Test
    void createsAndMapsCatalogItemIncludingMaterialCommand() {
        when(catalog.createCatalogItem(eq(actorId), eq(clinicId), any(CreateCatalogItemCommand.class))).thenReturn(item);
        var request = new CreateTreatmentCatalogItemRequest("Cleaning", "PREVENTIVE", "Routine cleaning",
                new BigDecimal("500.00"), 45, List.of(new CatalogMaterialRequest(materialId, new BigDecimal("2"))), null, null);

        var response = controller.createItem(clinicId, request);

        assertEquals(HttpStatus.CREATED, response.getStatusCode());
        assertEquals(itemId, response.getBody().id());
        assertEquals("Paste", response.getBody().materials().getFirst().materialName());
        var captor = ArgumentCaptor.forClass(CreateCatalogItemCommand.class);
        verify(catalog).createCatalogItem(eq(actorId), eq(clinicId), captor.capture());
        assertEquals(materialId, captor.getValue().materials().getFirst().materialId());
        assertEquals(new BigDecimal("2"), captor.getValue().materials().getFirst().typicalQuantity());
    }

    @Test
    void seedsAndListsItems() {
        when(catalog.seedCatalogForSpecialty(actorId, clinicId))
                .thenReturn(new ManageTreatmentCatalogUseCase.SeedResult(1, 2, List.of(item)));
        when(catalog.getCatalogItemsByClinic(actorId, clinicId, true)).thenReturn(List.of(item));

        var seeded = controller.seedCatalog(clinicId);
        var listed = controller.getItems(clinicId, true);

        assertEquals(HttpStatus.CREATED, seeded.getStatusCode());
        assertEquals(1, seeded.getBody().created());
        assertEquals(2, seeded.getBody().skipped());
        assertEquals(itemId, seeded.getBody().items().getFirst().id());
        assertEquals(List.of(itemId), listed.getBody().stream().map(row -> row.id()).toList());
    }

    @Test
    void returnsFoundItemOrNotFound() {
        when(catalog.getCatalogItem(actorId, itemId, clinicId)).thenReturn(Optional.of(item));
        var found = controller.getItem(clinicId, itemId);
        assertEquals(HttpStatus.OK, found.getStatusCode());
        assertEquals(itemId, found.getBody().id());

        when(catalog.getCatalogItem(actorId, itemId, clinicId)).thenReturn(Optional.empty());
        assertEquals(HttpStatus.NOT_FOUND, controller.getItem(clinicId, itemId).getStatusCode());
    }

    @Test
    void updatesWithNullMaterialListAndDeactivates() {
        var noMaterials = TreatmentCatalogItem.builder().id(itemId).clinicId(clinicId).name("Cleaning")
                .materials(null).build();
        when(catalog.updateCatalogItem(eq(actorId), eq(itemId), eq(clinicId), any())).thenReturn(noMaterials);

        var updated = controller.updateItem(clinicId, itemId, new UpdateTreatmentCatalogItemRequest(
                "Cleaning", "PREVENTIVE", null, BigDecimal.TEN, 30, null, false, null, null));
        var deleted = controller.deactivateItem(clinicId, itemId);

        assertTrue(updated.getBody().materials().isEmpty());
        assertEquals(HttpStatus.NO_CONTENT, deleted.getStatusCode());
        verify(catalog).deactivateCatalogItem(actorId, itemId, clinicId);
    }
}
