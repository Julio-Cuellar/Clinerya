package com.jclinical.treatments.domain.service;

import com.jclinical.core.domain.ClinicSpecialty;
import com.jclinical.core.security.PatientAccessAuthorizationPort;
import com.jclinical.core.security.PatientAccessAuthorizationPort.AccessDecision;
import com.jclinical.core.security.PatientAccessAuthorizationPort.AccessLevel;
import com.jclinical.treatments.domain.model.ItemProgressStatus;
import com.jclinical.treatments.domain.model.Quotation;
import com.jclinical.treatments.domain.model.QuotationStatus;
import com.jclinical.treatments.domain.ports.in.ManageQuotationUseCase.CreateQuotationCommand;
import com.jclinical.treatments.domain.ports.in.ManageQuotationUseCase.MaterialLineCommand;
import com.jclinical.treatments.domain.ports.in.ManageQuotationUseCase.QuotationItemCommand;
import com.jclinical.treatments.domain.ports.in.ManageQuotationUseCase.ReplaceItemsCommand;
import com.jclinical.treatments.domain.ports.in.ManageQuotationUseCase.UpdateHeaderCommand;
import com.jclinical.treatments.domain.ports.out.ClinicSpecialtyPort;
import com.jclinical.treatments.domain.ports.out.InventoryMaterialPort;
import com.jclinical.treatments.domain.ports.out.PatientValidatorPort;
import com.jclinical.treatments.domain.ports.out.QuotationRepositoryPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class QuotationServiceWorkflowTest {
    @Mock QuotationRepositoryPort quotationRepository;
    @Mock PatientValidatorPort patientValidator;
    @Mock InventoryMaterialPort inventoryMaterialPort;
    @Mock PatientAccessAuthorizationPort accessAuthorizationPort;
    @Mock ClinicSpecialtyPort clinicSpecialtyPort;

    private QuotationService service;
    private UUID patientId;
    private UUID clinicId;
    private UUID userId;
    private UUID quotationId;

    @BeforeEach
    void setUp() {
        service = new QuotationService(quotationRepository, patientValidator, inventoryMaterialPort, accessAuthorizationPort, clinicSpecialtyPort);
        patientId = UUID.randomUUID();
        clinicId = UUID.randomUUID();
        userId = UUID.randomUUID();
        quotationId = UUID.randomUUID();
        when(patientValidator.existsByIdAndClinicId(patientId, clinicId)).thenReturn(true);
        when(accessAuthorizationPort.resolveAccess(userId, clinicId, patientId)).thenReturn(new AccessDecision(AccessLevel.READ_WRITE, false));
        when(quotationRepository.save(any(Quotation.class))).thenAnswer(call -> call.getArgument(0));
    }

    private QuotationItemCommand item(String description, BigDecimal labor, List<MaterialLineCommand> materials, BigDecimal discount) {
        return new QuotationItemCommand(null, description, null, labor, materials, discount);
    }

    private Quotation draft() {
        return Quotation.builder().id(quotationId).clinicId(clinicId).patientId(patientId).status(QuotationStatus.DRAFT).items(List.of()).build();
    }

    @Test
    void createsQuotationWithDefaultsAndBothInventoryAndManualMaterials() {
        UUID inventoryId = UUID.randomUUID();
        when(clinicSpecialtyPort.findByClinicId(clinicId)).thenReturn(Optional.of(ClinicSpecialty.ODONTOLOGIA));
        when(inventoryMaterialPort.findActiveMaterial(inventoryId, clinicId)).thenReturn(Optional.of(
                new InventoryMaterialPort.MaterialSnapshot(inventoryId, "Resina", new BigDecimal("12.50"))));
        var materials = List.of(
                new MaterialLineCommand(inventoryId, null, new BigDecimal("2"), null),
                new MaterialLineCommand(null, "Guantes", new BigDecimal("3"), new BigDecimal("4.25")));
        var created = service.createQuotation(patientId, clinicId, userId,
                new CreateQuotationCommand(null, "Plan inicial", null, List.of(item("Restauración", new BigDecimal("100"), materials, new BigDecimal("10")))));

        assertEquals(LocalDate.now(), created.getQuotationDate());
        assertEquals(QuotationStatus.DRAFT, created.getStatus());
        assertEquals(userId, created.getCreatedByUserId());
        assertEquals(new BigDecimal("123.98"), created.grandTotal());
        assertEquals("Resina", created.getItems().get(0).getMaterials().get(0).getMaterialName());
        assertEquals(new BigDecimal("12.50"), created.getItems().get(0).getMaterials().get(0).getUnitCostAtQuote());
        assertEquals("Guantes", created.getItems().get(0).getMaterials().get(1).getMaterialName());
        verify(clinicSpecialtyPort).findByClinicId(clinicId);
    }

    @Test
    void validatesPatientItemDiscountAndMaterialInputsBeforeSaving() {
        when(patientValidator.existsByIdAndClinicId(patientId, clinicId)).thenReturn(false);
        assertThrows(IllegalArgumentException.class, () -> service.createQuotation(patientId, clinicId, userId,
                new CreateQuotationCommand(null, null, null, List.of())));
        when(patientValidator.existsByIdAndClinicId(patientId, clinicId)).thenReturn(true);

        assertThrows(IllegalArgumentException.class, () -> service.createQuotation(patientId, clinicId, userId,
                new CreateQuotationCommand(null, null, null, List.of(item(" ", BigDecimal.ONE, List.of(), null)))));
        assertThrows(IllegalArgumentException.class, () -> service.createQuotation(patientId, clinicId, userId,
                new CreateQuotationCommand(null, null, null, List.of(item("Tratamiento", new BigDecimal("-1"), List.of(), null)))));
        assertThrows(IllegalArgumentException.class, () -> service.createQuotation(patientId, clinicId, userId,
                new CreateQuotationCommand(null, null, null, List.of(item("Tratamiento", BigDecimal.ONE, List.of(), new BigDecimal("101"))))));
        assertThrows(IllegalArgumentException.class, () -> service.createQuotation(patientId, clinicId, userId,
                new CreateQuotationCommand(null, null, null, List.of(item("Tratamiento", BigDecimal.ONE,
                        List.of(new MaterialLineCommand(null, "Manual", BigDecimal.ZERO, BigDecimal.ONE)), null)))));
        assertThrows(IllegalArgumentException.class, () -> service.createQuotation(patientId, clinicId, userId,
                new CreateQuotationCommand(null, null, null, List.of(item("Tratamiento", BigDecimal.ONE,
                        List.of(new MaterialLineCommand(null, " ", BigDecimal.ONE, BigDecimal.ONE)), null)))));
        assertThrows(IllegalArgumentException.class, () -> service.createQuotation(patientId, clinicId, userId,
                new CreateQuotationCommand(null, null, null, List.of(item("Tratamiento", BigDecimal.ONE,
                        List.of(new MaterialLineCommand(null, "Manual", BigDecimal.ONE, null)), null)))));
        verify(quotationRepository, never()).save(any());
    }

    @Test
    void updatesHeadersItemsStatusProgressAndAllowsReadsAndDraftDeletion() {
        var existingItem = item("Limpieza", new BigDecimal("50"), List.of(), null);
        Quotation existing = service.createQuotation(patientId, clinicId, userId,
                new CreateQuotationCommand(LocalDate.of(2026, 1, 1), null, null, List.of(existingItem)));
        when(quotationRepository.findByIdAndPatientIdAndClinicId(quotationId, patientId, clinicId)).thenReturn(Optional.of(existing));

        service.updateQuotationHeader(quotationId, patientId, clinicId, userId,
                new UpdateHeaderCommand("Actualizada", LocalDate.of(2026, 12, 31), LocalDate.of(2026, 2, 1)));
        assertEquals("Actualizada", existing.getNotes());
        assertEquals(LocalDate.of(2026, 12, 31), existing.getValidUntil());
        service.replaceQuotationItems(quotationId, patientId, clinicId, userId,
                new ReplaceItemsCommand(List.of(item("Resina", new BigDecimal("80"), List.of(), null))));
        UUID itemId = existing.getItems().get(0).getId();
        service.updateItemProgress(quotationId, itemId, patientId, clinicId, userId, ItemProgressStatus.IN_PROGRESS);
        assertEquals(ItemProgressStatus.IN_PROGRESS, existing.getItems().get(0).getProgressStatus());
        when(quotationRepository.findByPatientIdAndClinicIdOrderByCreatedAtDesc(patientId, clinicId)).thenReturn(List.of(existing));
        assertTrue(service.getQuotation(quotationId, patientId, clinicId, userId).isPresent());
        assertFalse(service.getQuotationsByPatient(patientId, clinicId, userId).isEmpty());
        service.deleteQuotation(quotationId, patientId, clinicId, userId);
        verify(quotationRepository).deleteById(quotationId);
    }

    @Test
    void enforcesStatusTransitionsAndDraftOnlyDeletion() {
        Quotation quotation = draft();
        when(quotationRepository.findByIdAndPatientIdAndClinicId(quotationId, patientId, clinicId)).thenReturn(Optional.of(quotation));
        service.transitionStatus(quotationId, patientId, clinicId, userId, QuotationStatus.SENT);
        assertEquals(QuotationStatus.SENT, quotation.getStatus());
        service.transitionStatus(quotationId, patientId, clinicId, userId, QuotationStatus.ACCEPTED);
        assertEquals(QuotationStatus.ACCEPTED, quotation.getStatus());
        assertThrows(IllegalStateException.class, () -> service.deleteQuotation(quotationId, patientId, clinicId, userId));
        assertThrows(IllegalArgumentException.class, () -> service.updateItemProgress(quotationId, UUID.randomUUID(), patientId, clinicId, userId, ItemProgressStatus.COMPLETED));
    }
}
