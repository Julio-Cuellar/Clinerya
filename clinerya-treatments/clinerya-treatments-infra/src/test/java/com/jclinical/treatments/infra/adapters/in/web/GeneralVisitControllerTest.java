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
class GeneralVisitControllerTest {

    @Mock ManageVisitsUseCase visits;
    @Mock CurrentUserResolver currentUser;
    @InjectMocks GeneralVisitController controller;

    @Test
    void registersGeneralVisitAndMapsNestedMaterialUsage() {
        UUID patientId = UUID.randomUUID();
        UUID clinicId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        UUID doctorId = UUID.randomUUID();
        UUID materialId = UUID.randomUUID();
        UUID lineItemId = UUID.randomUUID();
        UUID usageId = UUID.randomUUID();
        when(currentUser.getCurrentUserId()).thenReturn(actorId);
        var usage = new VisitMaterialUsage(usageId, materialId, "Composite", new BigDecimal("1.5"));
        var lineItem = new VisitLineItem(lineItemId, null, List.of(usage));
        var visit = new Visit(UUID.randomUUID(), clinicId, patientId, null, LocalDate.of(2026, 6, 2),
                doctorId, "urgent", List.of(lineItem), null, null);
        when(visits.registerVisit(eq(patientId), eq(null), eq(clinicId), eq(actorId), any(RegisterVisitCommand.class)))
                .thenReturn(visit);
        var request = new CreateVisitRequest(clinicId, visit.getVisitDate(), doctorId, "urgent",
                List.of(new CreateVisitRequest.CreateVisitLineItemRequest(null,
                        List.of(new CreateVisitRequest.CreateVisitMaterialUsageRequest(materialId, "Composite", new BigDecimal("1.5"))))));

        var response = controller.registerGeneralVisit(patientId, request);

        assertEquals(HttpStatus.CREATED, response.getStatusCode());
        assertEquals(visit.getId(), response.getBody().id());
        assertEquals(materialId, response.getBody().items().getFirst().materialsUsed().getFirst().materialId());
        var command = ArgumentCaptor.forClass(RegisterVisitCommand.class);
        verify(visits).registerVisit(eq(patientId), eq(null), eq(clinicId), eq(actorId), command.capture());
        assertEquals(new BigDecimal("1.5"), command.getValue().items().getFirst().materialsUsed().getFirst().actualQuantity());
    }

    @Test
    void supportsRequestsWithoutLineItems() {
        UUID patientId = UUID.randomUUID();
        UUID clinicId = UUID.randomUUID();
        when(currentUser.getCurrentUserId()).thenReturn(UUID.randomUUID());
        when(visits.registerVisit(eq(patientId), eq(null), eq(clinicId), any(), any())).thenReturn(
                new Visit(UUID.randomUUID(), clinicId, patientId, null, LocalDate.now(), null, null, List.of(), null, null));

        var response = controller.registerGeneralVisit(patientId,
                new CreateVisitRequest(clinicId, LocalDate.now(), null, null, null));

        assertEquals(HttpStatus.CREATED, response.getStatusCode());
        assertEquals(List.of(), response.getBody().items());
    }
}
