package com.jclinical.treatments.infra.adapters.in.web;

import com.jclinical.treatments.domain.model.ItemProgressStatus;
import com.jclinical.treatments.domain.model.Quotation;
import com.jclinical.treatments.domain.model.QuotationItem;
import com.jclinical.treatments.domain.model.QuotationItemMaterial;
import com.jclinical.treatments.domain.model.QuotationStatus;
import com.jclinical.treatments.domain.ports.in.ManageQuotationUseCase;
import com.jclinical.treatments.domain.ports.in.ManageQuotationUseCase.CreateQuotationCommand;
import com.jclinical.treatments.infra.adapters.in.web.dto.CreateQuotationRequest;
import com.jclinical.treatments.infra.adapters.in.web.dto.MaterialLineRequest;
import com.jclinical.treatments.infra.adapters.in.web.dto.QuotationItemRequest;
import com.jclinical.treatments.infra.adapters.in.web.dto.ReplaceQuotationItemsRequest;
import com.jclinical.treatments.infra.adapters.in.web.dto.TransitionQuotationStatusRequest;
import com.jclinical.treatments.infra.adapters.in.web.dto.UpdateItemProgressRequest;
import com.jclinical.treatments.infra.adapters.in.web.dto.UpdateQuotationHeaderRequest;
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
import java.time.LocalDate;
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
class QuotationControllerTest {

    @Mock ManageQuotationUseCase quotations;
    @Mock CurrentUserResolver currentUser;
    @InjectMocks QuotationController controller;

    private final UUID patientId = UUID.randomUUID();
    private final UUID clinicId = UUID.randomUUID();
    private final UUID actorId = UUID.randomUUID();
    private final UUID quotationId = UUID.randomUUID();
    private final UUID itemId = UUID.randomUUID();
    private final UUID materialId = UUID.randomUUID();
    private Quotation quotation;

    @BeforeEach
    void setUp() {
        var material = QuotationItemMaterial.builder().id(UUID.randomUUID()).materialId(materialId)
                .materialName("Resin").estimatedQuantity(new BigDecimal("2"))
                .unitCostAtQuote(new BigDecimal("10.00")).build();
        var item = QuotationItem.builder().id(itemId).description("Filling").laborCharge(new BigDecimal("100.00"))
                .materials(List.of(material)).discountPercentage(new BigDecimal("10")).progressStatus(ItemProgressStatus.PENDING).build();
        quotation = Quotation.builder().id(quotationId).patientId(patientId).clinicId(clinicId)
                .createdByUserId(actorId).quotationDate(LocalDate.of(2026, 6, 1)).status(QuotationStatus.DRAFT)
                .notes("estimate").validUntil(LocalDate.of(2026, 7, 1)).items(List.of(item)).build();
        when(currentUser.getCurrentUserId()).thenReturn(actorId);
    }

    @Test
    void createsQuotationUsingAuthenticatedActorAndMapsTotals() {
        when(quotations.createQuotation(eq(patientId), eq(clinicId), eq(actorId), any(CreateQuotationCommand.class)))
                .thenReturn(quotation);
        var request = new CreateQuotationRequest(clinicId, quotation.getQuotationDate(), "estimate", quotation.getValidUntil(),
                List.of(new QuotationItemRequest(null, "Filling", 12, new BigDecimal("100.00"),
                        List.of(new MaterialLineRequest(materialId, "Resin", new BigDecimal("2"), null)),
                        new BigDecimal("10"))));

        var response = controller.createQuotation(patientId, request);

        assertEquals(HttpStatus.CREATED, response.getStatusCode());
        assertEquals(quotationId, response.getBody().id());
        assertEquals(new BigDecimal("108.00"), response.getBody().grandTotal());
        assertEquals(new BigDecimal("20.00"), response.getBody().items().getFirst().materials().getFirst().estimatedCost());
        var command = ArgumentCaptor.forClass(CreateQuotationCommand.class);
        verify(quotations).createQuotation(eq(patientId), eq(clinicId), eq(actorId), command.capture());
        assertEquals(new BigDecimal("2"), command.getValue().items().getFirst().materials().getFirst().estimatedQuantity());
    }

    @Test
    void listsFindsAndReturnsNotFoundQuotation() {
        when(quotations.getQuotationsByPatient(patientId, clinicId, actorId)).thenReturn(List.of(quotation));
        when(quotations.getQuotation(quotationId, patientId, clinicId, actorId)).thenReturn(Optional.of(quotation));

        var list = controller.getQuotations(patientId, clinicId);
        var found = controller.getQuotation(patientId, quotationId, clinicId);
        assertEquals(List.of(quotationId), list.getBody().stream().map(row -> row.id()).toList());
        assertEquals(HttpStatus.OK, found.getStatusCode());
        assertEquals(quotationId, found.getBody().id());

        when(quotations.getQuotation(quotationId, patientId, clinicId, actorId)).thenReturn(Optional.empty());
        assertEquals(HttpStatus.NOT_FOUND, controller.getQuotation(patientId, quotationId, clinicId).getStatusCode());
    }

    @Test
    void updatesQuotationAndDeletesIt() {
        when(quotations.updateQuotationHeader(eq(quotationId), eq(patientId), eq(clinicId), eq(actorId), any())).thenReturn(quotation);
        when(quotations.replaceQuotationItems(eq(quotationId), eq(patientId), eq(clinicId), eq(actorId), any())).thenReturn(quotation);
        when(quotations.transitionStatus(quotationId, patientId, clinicId, actorId, QuotationStatus.SENT)).thenReturn(quotation);
        when(quotations.updateItemProgress(quotationId, itemId, patientId, clinicId, actorId, ItemProgressStatus.COMPLETED)).thenReturn(quotation);

        assertEquals(HttpStatus.OK, controller.updateHeader(patientId, quotationId,
                new UpdateQuotationHeaderRequest(clinicId, "revised", LocalDate.of(2026, 8, 1), LocalDate.now())).getStatusCode());
        assertEquals(HttpStatus.OK, controller.replaceItems(patientId, quotationId,
                new ReplaceQuotationItemsRequest(clinicId, List.of(new QuotationItemRequest(null, "Filling", 12,
                        BigDecimal.TEN, null, BigDecimal.ZERO)))).getStatusCode());
        assertEquals(quotationId, controller.transitionStatus(patientId, quotationId,
                new TransitionQuotationStatusRequest(clinicId, QuotationStatus.SENT)).getBody().id());
        assertEquals(quotationId, controller.updateItemProgress(patientId, quotationId, itemId,
                new UpdateItemProgressRequest(clinicId, ItemProgressStatus.COMPLETED)).getBody().id());
        assertEquals(HttpStatus.NO_CONTENT, controller.deleteQuotation(patientId, quotationId, clinicId).getStatusCode());
        verify(quotations).deleteQuotation(quotationId, patientId, clinicId, actorId);
    }

    @Test
    void mapsItemsWithNoMaterialRows() {
        Quotation withoutMaterials = Quotation.builder().id(quotationId).clinicId(clinicId).patientId(patientId)
                .items(List.of(QuotationItem.builder().id(itemId).laborCharge(BigDecimal.TEN).materials(null).build())).build();
        when(quotations.getQuotation(quotationId, patientId, clinicId, actorId)).thenReturn(Optional.of(withoutMaterials));

        var response = controller.getQuotation(patientId, quotationId, clinicId);

        assertTrue(response.getBody().items().getFirst().materials().isEmpty());
    }
}
