package com.jclinical.records.domain.service;

import com.jclinical.records.domain.model.MedicalHistoryTemplate;
import com.jclinical.records.domain.ports.in.ManageHistoryTemplateUseCase.CreateTemplateCommand;
import com.jclinical.records.domain.ports.in.ManageHistoryTemplateUseCase.UpdateTemplateCommand;
import com.jclinical.records.domain.ports.out.MedicalHistoryTemplateRepositoryPort;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class HistoryTemplateServiceTest {

    @Mock
    private MedicalHistoryTemplateRepositoryPort templateRepository;

    @InjectMocks
    private HistoryTemplateService service;

    private final UUID clinicId = UUID.randomUUID();
    private final UUID templateId = UUID.randomUUID();

    private MedicalHistoryTemplate existing() {
        return MedicalHistoryTemplate.builder().id(templateId).clinicId(clinicId).name("General")
                .description("Anterior").schemaJson("{}").active(true).build();
    }

    @Test
    void createBuildsActiveTemplateForTheClinic() {
        when(templateRepository.save(any(MedicalHistoryTemplate.class))).thenAnswer(inv -> inv.getArgument(0));

        MedicalHistoryTemplate created = service.createTemplate(clinicId,
                new CreateTemplateCommand("Pediatria", "Historia pediatrica", "{\"fields\":[]}"));

        assertNotNull(created.getId());
        assertEquals(clinicId, created.getClinicId());
        assertEquals("Pediatria", created.getName());
        assertEquals("Historia pediatrica", created.getDescription());
        assertEquals("{\"fields\":[]}", created.getSchemaJson());
        assertTrue(created.isActive());
        assertNotNull(created.getCreatedAt());
    }

    @Test
    void updateFailsWhenTemplateBelongsToAnotherClinic() {
        when(templateRepository.findByIdAndClinicId(templateId, clinicId)).thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class, () -> service.updateTemplate(templateId, clinicId,
                new UpdateTemplateCommand("Nuevo", "Desc", "{}", true)));

        verify(templateRepository, never()).save(any());
    }

    @Test
    void updateReplacesAllEditableFields() {
        MedicalHistoryTemplate template = existing();
        when(templateRepository.findByIdAndClinicId(templateId, clinicId)).thenReturn(Optional.of(template));
        when(templateRepository.save(template)).thenReturn(template);

        MedicalHistoryTemplate updated = service.updateTemplate(templateId, clinicId,
                new UpdateTemplateCommand("Nuevo", "Nueva desc", "{\"v\":2}", false));

        assertEquals("Nuevo", updated.getName());
        assertEquals("Nueva desc", updated.getDescription());
        assertEquals("{\"v\":2}", updated.getSchemaJson());
        assertFalse(updated.isActive());
        assertNotNull(updated.getUpdatedAt());
    }

    @Test
    void getTemplateDelegatesToRepositoryScopedByClinic() {
        MedicalHistoryTemplate template = existing();
        when(templateRepository.findByIdAndClinicId(templateId, clinicId)).thenReturn(Optional.of(template));

        assertEquals(Optional.of(template), service.getTemplate(templateId, clinicId));
    }

    @Test
    void getTemplatesByClinicReturnsRepositoryList() {
        List<MedicalHistoryTemplate> templates = List.of(existing());
        when(templateRepository.findByClinicId(clinicId)).thenReturn(templates);

        assertSame(templates, service.getTemplatesByClinic(clinicId));
    }

    @Test
    void deleteFailsWhenTemplateDoesNotExist() {
        when(templateRepository.findByIdAndClinicId(templateId, clinicId)).thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class, () -> service.deleteTemplate(templateId, clinicId));

        verify(templateRepository, never()).save(any());
    }

    @Test
    void deleteIsLogicalAndKeepsTheTemplate() {
        MedicalHistoryTemplate template = existing();
        when(templateRepository.findByIdAndClinicId(templateId, clinicId)).thenReturn(Optional.of(template));

        service.deleteTemplate(templateId, clinicId);

        assertFalse(template.isActive());
        verify(templateRepository).save(template);
    }
}
