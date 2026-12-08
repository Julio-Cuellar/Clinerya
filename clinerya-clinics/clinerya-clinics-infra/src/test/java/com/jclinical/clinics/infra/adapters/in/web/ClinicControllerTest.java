package com.jclinical.clinics.infra.adapters.in.web;

import com.jclinical.clinics.domain.model.Clinic;
import com.jclinical.clinics.domain.ports.in.ManageClinicUseCase;
import com.jclinical.clinics.infra.adapters.in.web.dto.CreateClinicRequest;
import com.jclinical.clinics.infra.adapters.in.web.dto.UpdateClinicRequest;
import com.jclinical.clinics.infra.adapters.in.web.dto.UpdateClinicSpecialtyRequest;
import com.jclinical.clinics.infra.config.ClinicDomainConfig;
import com.jclinical.clinics.infra.adapters.out.accounting.DefaultPettyCashProvisioner;
import com.jclinical.core.domain.ClinicSpecialty;
import com.jclinical.users.infra.security.CurrentUserResolver;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ClinicControllerTest {

    private final ManageClinicUseCase manage = mock(ManageClinicUseCase.class);
    private final CurrentUserResolver currentUser = mock(CurrentUserResolver.class);
    private final DefaultPettyCashProvisioner pettyCash = mock(DefaultPettyCashProvisioner.class);
    private final ClinicController controller = new ClinicController(manage, currentUser,
            new ClinicDomainConfig().clinicMapper(), pettyCash);
    private final UUID owner = UUID.randomUUID();
    private final UUID clinicId = UUID.randomUUID();

    @Test
    void createsClinicAndProvisionsDefaultPettyCash() {
        when(currentUser.getCurrentUserId()).thenReturn(owner);
        when(manage.createClinic(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any())).thenReturn(clinic());

        var response = controller.createClinic(new CreateClinicRequest("Clínica Norte", "norte@example.test",
                "America/Mexico_City", "Clínica Norte SA", "ABC010101AAA", "601", "Reforma 1", "Centro",
                "Monterrey", "Nuevo León", "64000", "8112345678", "COFEPRIS-1", "Dra. Pérez", "1234567",
                true, null, null));

        assertEquals(201, response.getStatusCode().value());
        assertEquals(clinicId, response.getBody().id());
        verify(pettyCash).ensureForClinic(clinicId);
    }

    @Test
    void updatesClinicAndSpecialty() {
        when(currentUser.getCurrentUserId()).thenReturn(owner);
        when(manage.updateClinic(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(), any(), any())).thenReturn(clinic());
        var request = new UpdateClinicRequest("Clínica Norte", "Clínica Norte SA", "ABC010101AAA", "601",
                "Reforma 1", "Centro", "Monterrey", "Nuevo León", "64000", "8112345678", "norte@example.test",
                "logo.png", "America/Mexico_City", "privacidad.pdf", "COFEPRIS-1", "Dra. Pérez", "1234567", 4);
        assertEquals(200, controller.updateClinic(clinicId, request).getStatusCode().value());

        when(manage.updateSpecialty(owner, clinicId, ClinicSpecialty.ODONTOLOGIA)).thenReturn(clinic());
        var response = controller.updateSpecialty(clinicId, new UpdateClinicSpecialtyRequest(ClinicSpecialty.ODONTOLOGIA));
        assertEquals(ClinicSpecialty.ODONTOLOGIA, response.getBody().specialty());
    }

    @Test
    void retrievesOneOrAllClinicsForAuthenticatedOwner() {
        when(currentUser.getCurrentUserId()).thenReturn(owner);
        when(manage.getClinic(owner, clinicId)).thenReturn(clinic());
        when(manage.getClinicsByOwner(owner)).thenReturn(List.of(clinic()));

        assertEquals(clinicId, controller.getClinic(clinicId).getBody().id());
        assertEquals("Clínica Norte", controller.getClinics().getBody().getFirst().name());
    }

    private Clinic clinic() {
        return Clinic.builder().id(clinicId).ownerUserId(owner).name("Clínica Norte")
                .specialty(ClinicSpecialty.ODONTOLOGIA).active(true).createdAt(LocalDateTime.now()).build();
    }
}
