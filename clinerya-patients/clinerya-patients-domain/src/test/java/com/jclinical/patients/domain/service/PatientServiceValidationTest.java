package com.jclinical.patients.domain.service;

import com.jclinical.patients.domain.model.Address;
import com.jclinical.patients.domain.model.EmergencyContact;
import com.jclinical.patients.domain.model.Gender;
import com.jclinical.patients.domain.model.Patient;
import com.jclinical.patients.domain.ports.in.RegisterPatientUseCase.RegisterPatientCommand;
import com.jclinical.patients.domain.ports.in.UpdatePatientUseCase.UpdatePatientCommand;
import com.jclinical.patients.domain.ports.out.PatientRepositoryPort;
import com.jclinical.patients.domain.ports.out.PatientHistoryPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PatientServiceValidationTest {

    private final PatientRepositoryPort repository = mock(PatientRepositoryPort.class);
    private final PatientHistoryPort historyPort = (patientId, clinicId) -> false;
    private final PatientService service = new PatientService(repository, historyPort);
    private final UUID clinicId = UUID.randomUUID();
    private final UUID patientId = UUID.randomUUID();
    private final Patient existing = Patient.builder()
            .id(patientId)
            .clinicId(clinicId)
            .firstName("Ana")
            .lastNamePaterno("Díaz")
            .curp("GODE561231HDFRRN09")
            .createdAt(LocalDateTime.now().minusDays(1))
            .build();

    @BeforeEach
    void pacienteExistenteParaActualizar() {
        when(repository.findById(patientId)).thenReturn(Optional.of(existing));
    }

    @Test
    void rechazaNombresObligatoriosVaciosAlRegistrarYActualizar() {
        assertRegistroRechazado(registro(" ", "Díaz", null, "GODE561231HDFRRN09", LocalDate.of(1990, 1, 1),
                "+525512345678", "ana@example.mx", "Doctora", "Mexicana", direccionValida(), contactoValido()));
        assertRegistroRechazado(registro("Ana", "\t", null, "GODE561231HDFRRN09", LocalDate.of(1990, 1, 1),
                "+525512345678", "ana@example.mx", "Doctora", "Mexicana", direccionValida(), contactoValido()));
        assertActualizacionRechazada(actualizacion("\n", "Díaz", null, "GODE561231HDFRRN09",
                LocalDate.of(1990, 1, 1), "+525512345678", "ana@example.mx", "Doctora", "Mexicana",
                direccionValida(), contactoValido()));
        assertActualizacionRechazada(actualizacion("Ana", " ", null, "GODE561231HDFRRN09",
                LocalDate.of(1990, 1, 1), "+525512345678", "ana@example.mx", "Doctora", "Mexicana",
                direccionValida(), contactoValido()));
    }

    @Test
    void rechazaCurpQueNoCumpleElFormatoDeDieciochoCaracteresAlRegistrarYActualizar() {
        assertRegistroRechazado(registro("Ana", "Díaz", null, "123", LocalDate.of(1990, 1, 1),
                "+525512345678", "ana@example.mx", null, null, null, null));
        assertActualizacionRechazada(actualizacion("Ana", "Díaz", null, "GODE561231HDFRRN0X",
                LocalDate.of(1990, 1, 1), "+525512345678", "ana@example.mx", null, null, null, null));
    }

    @Test
    void rechazaCorreoYTelefonoConFormatoInvalido() {
        assertRegistroRechazado(registro("Ana", "Díaz", null, null, LocalDate.of(1990, 1, 1),
                "abc", "ana@example.mx", null, null, null, null));
        assertRegistroRechazado(registro("Ana", "Díaz", null, null, LocalDate.of(1990, 1, 1),
                "+525512345678", "correo-invalido", null, null, null, null));
        assertActualizacionRechazada(actualizacion("Ana", "Díaz", null, null, LocalDate.of(1990, 1, 1),
                "abc", "ana@example.mx", null, null, null, null));
        assertActualizacionRechazada(actualizacion("Ana", "Díaz", null, null, LocalDate.of(1990, 1, 1),
                "+525512345678", "ana@", null, null, null, null));
    }

    @Test
    void rechazaFechasDeNacimientoFueraDelRangoPermitidoAlRegistrarYActualizar() {
        assertRegistroRechazado(registro("Ana", "Díaz", null, null, LocalDate.of(2100, 1, 1),
                "+525512345678", null, null, null, null, null));
        assertRegistroRechazado(registro("Ana", "Díaz", null, null, LocalDate.of(1800, 1, 1),
                "+525512345678", null, null, null, null, null));
        assertActualizacionRechazada(actualizacion("Ana", "Díaz", null, null, LocalDate.of(2100, 1, 1),
                "+525512345678", null, null, null, null, null));
        assertActualizacionRechazada(actualizacion("Ana", "Díaz", null, null, LocalDate.of(1800, 1, 1),
                "+525512345678", null, null, null, null, null));
    }

    @Test
    void rechazaFechaDeNacimientoYTelefonoAusentesQueNoAceptaLaTabla() {
        assertRegistroRechazado(registro("Ana", "Díaz", null, null, null,
                "+525512345678", null, null, null, null, null));
        assertRegistroRechazado(registro("Ana", "Díaz", null, null, LocalDate.of(1990, 1, 1),
                null, null, null, null, null, null));
        assertActualizacionRechazada(actualizacion("Ana", "Díaz", null, null, null,
                "+525512345678", null, null, null, null, null));
        assertActualizacionRechazada(actualizacion("Ana", "Díaz", null, null, LocalDate.of(1990, 1, 1),
                null, null, null, null, null, null));
    }

    @Test
    void rechazaTextosQueExcedenLasLongitudesDeLasColumnasAlRegistrarYActualizar() {
        String demasiadoLargo = "x".repeat(256);
        assertRegistroRechazado(registro(demasiadoLargo, "Díaz", null, null, LocalDate.of(1990, 1, 1),
                "+525512345678", null, null, null, null, null));
        assertRegistroRechazado(registro("Ana", "Díaz", demasiadoLargo, null, LocalDate.of(1990, 1, 1),
                "+525512345678", null, null, null, null, null));
        assertRegistroRechazado(registro("Ana", demasiadoLargo, null, null, LocalDate.of(1990, 1, 1),
                "+525512345678", null, null, null, null, null));
        assertRegistroRechazado(registro("Ana", "Díaz", null, null, LocalDate.of(1990, 1, 1),
                "+525512345678", null, demasiadoLargo, null, null, null));
        assertRegistroRechazado(registro("Ana", "Díaz", null, null, LocalDate.of(1990, 1, 1),
                "+525512345678", null, null, demasiadoLargo, null, null));
        assertRegistroRechazado(registro("Ana", "Díaz", null, null, LocalDate.of(1990, 1, 1),
                "+525512345678", "x".repeat(251) + "@x.mx", null, null, null, null));
        assertRegistroRechazado(registro("Ana", "Díaz", null, null, LocalDate.of(1990, 1, 1),
                "+525512345678", null, null, null, Address.builder().street(demasiadoLargo).build(), null));
        assertRegistroRechazado(registro("Ana", "Díaz", null, null, LocalDate.of(1990, 1, 1),
                "+525512345678", null, null, null, Address.builder().zipCode(demasiadoLargo).build(), null));
        assertRegistroRechazado(registro("Ana", "Díaz", null, null, LocalDate.of(1990, 1, 1),
                "+525512345678", null, null, null, null,
                EmergencyContact.builder().fullName(demasiadoLargo).build()));
        assertRegistroRechazado(registro("Ana", "Díaz", null, null, LocalDate.of(1990, 1, 1),
                "+525512345678", null, null, null, null,
                EmergencyContact.builder().relationship(demasiadoLargo).build()));
        assertActualizacionRechazada(actualizacion("Ana", demasiadoLargo, null, null, LocalDate.of(1990, 1, 1),
                "+525512345678", null, null, null, null, null));
        assertActualizacionRechazada(actualizacion("Ana", "Díaz", null, null, LocalDate.of(1990, 1, 1),
                "+525512345678", null, null, demasiadoLargo, null, null));
        assertActualizacionRechazada(actualizacion("Ana", "Díaz", null, null, LocalDate.of(1990, 1, 1),
                "+525512345678", "x".repeat(251) + "@x.mx", null, null, null, null));
        assertActualizacionRechazada(actualizacion("Ana", "Díaz", null, null, LocalDate.of(1990, 1, 1),
                "+525512345678", null, null, null, Address.builder().state(demasiadoLargo).build(), null));
    }

    @Test
    void rechazaTelefonoQueExcedeLaLongitudRazonable() {
        String telefonoDemasiadoLargo = "1".repeat(21);
        assertRegistroRechazado(registro("Ana", "Díaz", null, null, LocalDate.of(1990, 1, 1),
                telefonoDemasiadoLargo, null, null, null, null, null));
        assertActualizacionRechazada(actualizacion("Ana", "Díaz", null, null, LocalDate.of(1990, 1, 1),
                telefonoDemasiadoLargo, null, null, null, null, null));
    }

    private void assertRegistroRechazado(RegisterPatientCommand command) {
        assertThrows(IllegalArgumentException.class, () -> service.registerPatient(command));
    }

    private void assertActualizacionRechazada(UpdatePatientCommand command) {
        assertThrows(IllegalArgumentException.class, () -> service.updatePatient(command));
    }

    private RegisterPatientCommand registro(String nombre, String apellidoPaterno, String apellidoMaterno,
                                             String curp, LocalDate fechaNacimiento, String telefono, String correo,
                                             String ocupacion, String nacionalidad, Address direccion,
                                             EmergencyContact contactoEmergencia) {
        return new RegisterPatientCommand(clinicId, nombre, apellidoPaterno, apellidoMaterno, curp,
                fechaNacimiento, Gender.FEMALE, telefono, correo, ocupacion, null, nacionalidad,
                null, direccion, contactoEmergencia);
    }

    private UpdatePatientCommand actualizacion(String nombre, String apellidoPaterno, String apellidoMaterno,
                                                String curp, LocalDate fechaNacimiento, String telefono, String correo,
                                                String ocupacion, String nacionalidad, Address direccion,
                                                EmergencyContact contactoEmergencia) {
        return new UpdatePatientCommand(patientId, nombre, apellidoPaterno, apellidoMaterno, curp,
                fechaNacimiento, Gender.FEMALE, telefono, correo, ocupacion, null, nacionalidad,
                null, direccion, contactoEmergencia);
    }

    private Address direccionValida() {
        return Address.builder().street("Reforma").outdoorNumber("10").colonia("Centro").build();
    }

    private EmergencyContact contactoValido() {
        return EmergencyContact.builder().fullName("Luis Díaz").relationship("Familiar").phone("5551234567").build();
    }
}
