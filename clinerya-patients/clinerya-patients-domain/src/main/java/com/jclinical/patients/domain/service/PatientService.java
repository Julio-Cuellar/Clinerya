package com.jclinical.patients.domain.service;

import com.jclinical.patients.domain.model.ConsentSource;
import com.jclinical.patients.domain.model.ContactConsent;
import com.jclinical.patients.domain.model.ContactConsentText;
import com.jclinical.patients.domain.model.Address;
import com.jclinical.patients.domain.model.EmergencyContact;
import com.jclinical.patients.domain.model.Patient;
import com.jclinical.patients.domain.ports.in.DeletePatientUseCase;
import com.jclinical.patients.domain.ports.in.GetPatientUseCase;
import com.jclinical.patients.domain.ports.in.RecordContactConsentUseCase;
import com.jclinical.patients.domain.ports.in.RegisterPatientUseCase;
import com.jclinical.patients.domain.ports.in.UpdatePatientUseCase;
import com.jclinical.patients.domain.ports.out.PatientRepositoryPort;
import com.jclinical.patients.domain.ports.out.PatientHistoryPort;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

public class PatientService implements RegisterPatientUseCase, GetPatientUseCase, UpdatePatientUseCase, DeletePatientUseCase,
        RecordContactConsentUseCase {

    private static final Pattern CURP_PATTERN = Pattern.compile(
            "^[A-Z][AEIOUX][A-Z]{2}\\d{6}[HM](AS|BC|BS|CC|CL|CM|CS|CH|DF|DG|GT|GR|HG|JC|MC|MN|MS|NT|NL|OC|PL|QT|QR|SP|SL|SR|TC|TS|TL|VZ|YN|ZS|NE)[B-DF-HJ-NP-TV-Z]{3}[A-Z0-9]\\d$");
    private static final Pattern EMAIL_PATTERN = Pattern.compile(
            "^[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)+$");
    private static final Pattern PHONE_PATTERN = Pattern.compile("^\\+?[0-9][0-9 ()-]*$");
    private static final int MAX_TEXT_LENGTH = 255;
    private static final int MAX_PHONE_LENGTH = 20;

    private final PatientRepositoryPort patientRepository;
    private final PatientHistoryPort patientHistoryPort;

    public PatientService(PatientRepositoryPort patientRepository) {
        this(patientRepository, (patientId, clinicId) -> false);
    }

    public PatientService(PatientRepositoryPort patientRepository, PatientHistoryPort patientHistoryPort) {
        this.patientRepository = patientRepository;
        this.patientHistoryPort = patientHistoryPort;
    }

    @Override
    public Patient registerPatient(RegisterPatientCommand command) {
        validatePatientFields(command.firstName(), command.lastNamePaterno(), command.lastNameMaterno(), command.curp(),
                command.dateOfBirth(), command.phone(), command.email(), command.occupation(), command.nationality(),
                command.address(), command.emergencyContact());
        ContactConsent consent = command.contactConsent() == null
                ? ContactConsent.notRecorded()
                : toConsent(command.contactConsent(), ConsentSource.CLINIC_REGISTRATION, command.phone(), command.email());
        if (command.curp() != null && !command.curp().trim().isEmpty()) {
            if (patientRepository.existsByCurpAndClinicId(command.curp().trim(), command.clinicId())) {
                throw new IllegalArgumentException("Ya existe un paciente registrado con el mismo CURP en esta clínica");
            }
        }

        Patient patient = Patient.builder()
                .id(UUID.randomUUID())
                .clinicId(command.clinicId())
                .firstName(command.firstName())
                .lastNamePaterno(command.lastNamePaterno())
                .lastNameMaterno(command.lastNameMaterno())
                .curp(command.curp() != null ? command.curp().trim().toUpperCase() : null)
                .dateOfBirth(command.dateOfBirth())
                .gender(command.gender())
                .phone(command.phone())
                .email(command.email())
                .occupation(command.occupation())
                .maritalStatus(command.maritalStatus())
                .nationality(command.nationality())
                .bloodType(command.bloodType())
                .address(command.address())
                .emergencyContact(command.emergencyContact())
                .contactConsent(consent)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();

        return patientRepository.save(patient);
    }

    @Override
    public Optional<Patient> getPatientById(UUID id) {
        return patientRepository.findById(id);
    }

    @Override
    public List<Patient> getPatientsByClinic(UUID clinicId) {
        return patientRepository.findByClinicId(clinicId);
    }

    @Override
    public Optional<Patient> updatePatient(UpdatePatientCommand command) {
        validatePatientFields(command.firstName(), command.lastNamePaterno(), command.lastNameMaterno(), command.curp(),
                command.dateOfBirth(), command.phone(), command.email(), command.occupation(), command.nationality(),
                command.address(), command.emergencyContact());
        return patientRepository.findById(command.id()).map(existing -> {
            String normalizedCurp = command.curp() != null ? command.curp().trim().toUpperCase() : null;
            if (normalizedCurp != null && !normalizedCurp.isEmpty() && !normalizedCurp.equals(existing.getCurp())) {
                if (patientRepository.existsByCurpAndClinicId(normalizedCurp, existing.getClinicId())) {
                    throw new IllegalArgumentException("Ya existe un paciente registrado con el mismo CURP en esta clínica");
                }
            }

            Patient patient = Patient.builder()
                    .id(existing.getId())
                    .clinicId(existing.getClinicId())
                    .firstName(command.firstName())
                    .lastNamePaterno(command.lastNamePaterno())
                    .lastNameMaterno(command.lastNameMaterno())
                    .curp(normalizedCurp)
                    .dateOfBirth(command.dateOfBirth())
                    .gender(command.gender())
                    .phone(command.phone())
                    .email(command.email())
                    .occupation(command.occupation())
                    .maritalStatus(command.maritalStatus())
                    .nationality(command.nationality())
                    .bloodType(command.bloodType())
                    .address(command.address())
                    .emergencyContact(command.emergencyContact())
                    .contactConsent(existing.getContactConsent())
                    .createdAt(existing.getCreatedAt())
                    .updatedAt(LocalDateTime.now())
                    .build();

            return patientRepository.save(patient);
        });
    }

    @Override
    public boolean deletePatient(UUID id) {
        if (!patientRepository.existsById(id)) {
            return false;
        }
        Patient patient = patientRepository.findById(id).orElse(null);
        if (patient != null) {
            return deletePatient(id, patient.getClinicId());
        }
        patientRepository.deleteById(id);
        return true;
    }

    @Override
    public boolean deletePatient(UUID id, UUID clinicId) {
        if (!patientRepository.existsById(id)) {
            return false;
        }
        Patient patient = patientRepository.findById(id).orElse(null);
        if (patient != null && !Objects.equals(clinicId, patient.getClinicId())) {
            return false;
        }
        if (patientHistoryPort.hasHistory(id, clinicId)) {
            throw new IllegalStateException(
                    "No se puede eliminar un paciente con citas, notas clínicas o cobros registrados.");
        }
        patientRepository.deleteById(id);
        return true;
    }

    @Override
    public Patient recordContactConsent(UUID patientId, UUID clinicId, ContactConsentDecision decision, ConsentSource source) {
        if (decision == null || source == null) {
            throw new IllegalArgumentException("La decision de contacto y su origen son obligatorios.");
        }
        Patient existing = patientRepository.findById(patientId)
                .filter(patient -> patient.getClinicId().equals(clinicId))
                .orElseThrow(() -> new IllegalArgumentException("El paciente no existe en esta clínica."));
        ContactConsent consent = toConsent(decision, source, existing.getPhone(), existing.getEmail());
        return patientRepository.save(existing.toBuilder()
                .contactConsent(consent)
                .updatedAt(LocalDateTime.now())
                .build());
    }

    private ContactConsent toConsent(ContactConsentDecision decision, ConsentSource source, String phone, String email) {
        if (decision.granted()) {
            if (!ContactConsentText.CURRENT_VERSION.equals(decision.textVersion())) {
                throw new IllegalArgumentException(
                        "El texto de autorización cambió. Vuelve a leerle al paciente el texto vigente antes de registrarlo.");
            }
            if (isBlank(phone) && isBlank(email)) {
                throw new IllegalArgumentException(
                        "Para autorizar el contacto el paciente debe tener al menos un celular o un correo.");
            }
        }
        return new ContactConsent(decision.granted(), decision.textVersion(), source,
                decision.recordedByUserId(), LocalDateTime.now());
    }

    private void validatePatientFields(String firstName, String lastNamePaterno, String lastNameMaterno, String curp,
                                       LocalDate dateOfBirth, String phone, String email, String occupation,
                                       String nationality, Address address, EmergencyContact emergencyContact) {
        if (isBlank(firstName) || isBlank(lastNamePaterno)) {
            throw new IllegalArgumentException("El nombre y el apellido paterno son obligatorios.");
        }
        validateLength(firstName, "El nombre");
        validateLength(lastNamePaterno, "El apellido paterno");
        validateLength(lastNameMaterno, "El apellido materno");
        validateLength(occupation, "La ocupación");
        validateLength(nationality, "La nacionalidad");

        if (curp != null && !curp.isBlank()) {
            validateLength(curp, "El CURP");
            if (!CURP_PATTERN.matcher(curp.trim().toUpperCase()).matches()) {
                throw new IllegalArgumentException("El CURP debe tener un formato válido de 18 caracteres.");
            }
        }

        if (dateOfBirth == null || dateOfBirth.isBefore(LocalDate.of(1900, 1, 1)) || dateOfBirth.isAfter(LocalDate.now())) {
            throw new IllegalArgumentException("La fecha de nacimiento debe estar entre 1900 y hoy.");
        }

        validatePatientPhone(phone);
        if (email != null && !email.isBlank()) {
            validateLength(email, "El correo electrónico");
            if (!EMAIL_PATTERN.matcher(email).matches()) {
                throw new IllegalArgumentException("El correo electrónico no tiene un formato válido.");
            }
        }

        if (address != null) {
            validateLength(address.getStreet(), "La calle");
            validateLength(address.getOutdoorNumber(), "El número exterior");
            validateLength(address.getIndoorNumber(), "El número interior");
            validateLength(address.getColonia(), "La colonia");
            validateLength(address.getMunicipality(), "El municipio");
            validateLength(address.getState(), "El estado");
            validateLength(address.getZipCode(), "El código postal");
        }
        if (emergencyContact != null) {
            validateLength(emergencyContact.getFullName(), "El nombre del contacto de emergencia");
            validateLength(emergencyContact.getRelationship(), "El parentesco del contacto de emergencia");
            if (!isBlank(emergencyContact.getPhone())) {
                validatePatientPhone(emergencyContact.getPhone());
            }
        }
    }

    private void validatePatientPhone(String phone) {
        if (phone == null || phone.length() > MAX_PHONE_LENGTH || !PHONE_PATTERN.matcher(phone).matches()) {
            throw new IllegalArgumentException("El teléfono debe contener entre 8 y 15 dígitos y un formato válido.");
        }
        long digits = phone.chars().filter(Character::isDigit).count();
        if (digits < 8 || digits > 15) {
            throw new IllegalArgumentException("El teléfono debe contener entre 8 y 15 dígitos y un formato válido.");
        }
    }

    private void validateLength(String value, String field) {
        if (value != null && value.length() > MAX_TEXT_LENGTH) {
            throw new IllegalArgumentException(field + " no puede exceder 255 caracteres.");
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
