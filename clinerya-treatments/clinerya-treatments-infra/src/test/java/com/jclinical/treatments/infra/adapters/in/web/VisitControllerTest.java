package com.jclinical.treatments.infra.adapters.in.web;

import com.jclinical.treatments.domain.model.Visit;
import com.jclinical.treatments.domain.model.VisitLineItem;
import com.jclinical.treatments.domain.model.VisitMaterialUsage;
import com.jclinical.treatments.domain.ports.in.ManageVisitsUseCase;
import com.jclinical.treatments.domain.ports.in.ManageVisitsUseCase.RegisterVisitCommand;
import com.jclinical.treatments.infra.adapters.in.web.dto.CreateVisitRequest;
import com.jclinical.users.infra.security.CurrentUserResolver;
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
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class VisitControllerTest {

    @Mock ManageVisitsUseCase visits;
    @Mock CurrentUserResolver currentUser;
    @InjectMocks VisitController controller;

    @Test
    void registersVisitForQuotationAndTransformsNestedMaterials() {
        UUID patientId = UUID.randomUUID();
        UUID clinicId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        UUID quotationId = UUID.randomUUID();
        UUID materialId = UUID.randomUUID();
        when(currentUser.getCurrentUserId()).thenReturn(actorId);
        var usage = new VisitMaterialUsage(UUID.randomUUID(), materialId, "Gloves", BigDecimal.ONE);
        var item = new VisitLineItem(UUID.randomUUID(), UUID.randomUUID(), List.of(usage));
        var visit = new Visit(UUID.randomUUID(), clinicId, patientId, quotationId, LocalDate.of(2026, 7, 4),
                UUID.randomUUID(), "follow-up", List.of(item), null, null);
        when(visits.registerVisit(eq(patientId), eq(quotationId), eq(clinicId), eq(actorId), any(RegisterVisitCommand.class)))
                .thenReturn(visit);
        var request = new CreateVisitRequest(clinicId, visit.getVisitDate(), visit.getDoctorId(), "follow-up",
                List.of(new CreateVisitRequest.CreateVisitLineItemRequest(item.getQuotationItemId(),
                        List.of(new CreateVisitRequest.CreateVisitMaterialUsageRequest(materialId, "Gloves", BigDecimal.ONE)))));

        var response = controller.registerVisit(patientId, quotationId, request);

        assertEquals(HttpStatus.CREATED, response.getStatusCode());
        assertEquals(quotationId, response.getBody().quotationId());
        assertEquals(materialId, response.getBody().items().getFirst().materialsUsed().getFirst().materialId());
        var command = ArgumentCaptor.forClass(RegisterVisitCommand.class);
        verify(visits).registerVisit(eq(patientId), eq(quotationId), eq(clinicId), eq(actorId), command.capture());
        assertEquals(item.getQuotationItemId(), command.getValue().items().getFirst().quotationItemId());
    }

    @Test
    void listsAndGetsVisitDetails() {
        UUID patientId = UUID.randomUUID();
        UUID clinicId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        UUID quotationId = UUID.randomUUID();
        UUID visitId = UUID.randomUUID();
        var visit = new Visit(visitId, clinicId, patientId, quotationId, LocalDate.now(), null, null, List.of(), null, null);
        when(currentUser.getCurrentUserId()).thenReturn(actorId);
        when(visits.getVisitsByQuotation(quotationId, patientId, clinicId, actorId)).thenReturn(List.of(visit));
        when(visits.getVisitDetails(visitId, patientId, clinicId, actorId)).thenReturn(visit);

        var listed = controller.getVisits(patientId, quotationId, clinicId);
        var details = controller.getVisitDetails(patientId, quotationId, visitId, clinicId);

        assertEquals(List.of(visitId), listed.getBody().stream().map(row -> row.id()).toList());
        assertEquals(visitId, details.getBody().id());
        verify(visits).getVisitsByQuotation(quotationId, patientId, clinicId, actorId);
        verify(visits).getVisitDetails(visitId, patientId, clinicId, actorId);
    }
}
