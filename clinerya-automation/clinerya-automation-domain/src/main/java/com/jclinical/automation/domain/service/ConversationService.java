package com.jclinical.automation.domain.service;

import com.jclinical.automation.domain.model.AvailableSlot;
import com.jclinical.automation.domain.model.ClinicInfo;
import com.jclinical.automation.domain.model.Conversation;
import com.jclinical.automation.domain.model.ConversationOption;
import com.jclinical.automation.domain.model.ConversationState;
import com.jclinical.automation.domain.model.InboundMessage;
import com.jclinical.automation.domain.model.OutboundReply;
import com.jclinical.automation.domain.model.AppointmentRequestResolvedEvent;
import com.jclinical.automation.domain.model.AppointmentRequestResolvedEvent.Outcome;
import com.jclinical.automation.domain.model.PatientNotification;
import com.jclinical.automation.domain.ports.in.HandleInboundMessageUseCase;
import com.jclinical.automation.domain.ports.in.HandleRequestOutcomeUseCase;
import com.jclinical.automation.domain.ports.out.AppointmentRequestPort;
import com.jclinical.automation.domain.ports.out.ClinicInfoPort;
import com.jclinical.automation.domain.ports.out.AppointmentRequestPort.NewAppointmentRequest;
import com.jclinical.automation.domain.ports.out.AppointmentRequestPort.ChoiceResult;
import com.jclinical.automation.domain.ports.out.AppointmentRequestPort.SlotNoLongerAvailableException;
import com.jclinical.automation.domain.ports.out.ConversationRepositoryPort;
import com.jclinical.automation.domain.ports.out.DoctorDirectoryPort;
import com.jclinical.automation.domain.ports.out.DoctorDirectoryPort.DoctorContact;
import com.jclinical.automation.domain.ports.out.IntentInterpreterPort;
import com.jclinical.automation.domain.ports.out.PatientDirectoryPort;
import com.jclinical.automation.domain.ports.out.PatientDirectoryPort.PatientContact;
import com.jclinical.automation.domain.ports.out.SlotAvailabilityPort;

import java.text.Normalizer;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Maquina de estados de la conversacion de citas (CU-2). Toda transicion sale de una opcion que el
 * propio motor ofrecio en el paso anterior: un boton o fila elegida se valida contra
 * {@link Conversation#offeredOptions()}, y el texto libre solo se traduce, con el interprete, a una
 * de esas mismas opciones. Lo que no encaja se vuelve a preguntar; nunca se improvisa una accion.
 */
public class ConversationService implements HandleInboundMessageUseCase, HandleRequestOutcomeUseCase {

    public static final String BOOK = "action:book";
    public static final String LAST_DOCTOR = "action:last-doctor";
    public static final String SHOW_DOCTORS = "action:show-doctors";
    public static final String DECLINE_OPTIONS = "action:decline-options";
    public static final String CLINIC_INFO = "action:clinic-info";

    static final String PATIENT_PREFIX = "patient:";
    static final String DOCTOR_PREFIX = "doctor:";
    static final String SLOT_PREFIX = "slot:";

    static final Duration IDLE_TIMEOUT = Duration.ofMinutes(30);
    static final int MAX_UNRECOGNIZED = 3;
    static final int SLOT_SEARCH_DAYS = 14;
    /** Tope de filas de una lista de WhatsApp. */
    static final int MAX_OPTIONS = 10;

    private static final Set<String> RESTART_WORDS = Set.of("menu", "inicio", "reiniciar", "empezar de nuevo");
    private static final List<ConversationOption> MENU_OPTIONS = List.of(
            new ConversationOption(BOOK, "Agendar una cita"),
            new ConversationOption(CLINIC_INFO, "Información de la clínica"));

    private final ConversationRepositoryPort conversations;
    private final PatientDirectoryPort patients;
    private final DoctorDirectoryPort doctors;
    private final SlotAvailabilityPort slots;
    private final AppointmentRequestPort requests;
    private final IntentInterpreterPort interpreter;
    private final ClinicInfoPort clinicInfo;
    private final NewPatientRegistration registration;
    private final Clock clock;

    public ConversationService(ConversationRepositoryPort conversations, PatientDirectoryPort patients,
                               DoctorDirectoryPort doctors, SlotAvailabilityPort slots,
                               AppointmentRequestPort requests, IntentInterpreterPort interpreter,
                               ClinicInfoPort clinicInfo, NewPatientRegistration registration, Clock clock) {
        this.conversations = conversations;
        this.patients = patients;
        this.doctors = doctors;
        this.slots = slots;
        this.requests = requests;
        this.interpreter = interpreter;
        this.clinicInfo = clinicInfo;
        this.registration = registration;
        this.clock = clock;
    }

    @Override
    public List<OutboundReply> handle(InboundMessage message) {
        LocalDateTime now = LocalDateTime.now(clock);
        Optional<Conversation> active = conversations.findActive(message.clinicId(), message.fromPhone())
                .flatMap(conversation -> expireIfIdle(conversation, now));

        if (active.isEmpty()) {
            return List.of(identify(Conversation.start(message.clinicId(), message.fromPhone(), now), now));
        }

        Conversation conversation = active.get();
        if (conversation.state() == ConversationState.ESPERANDO_MEDICO) {
            save(conversation, conversation.state(), conversation.offeredOptions(), 0, now);
            return List.of(OutboundReply.text("Tu solicitud con " + conversation.doctorName()
                    + " sigue pendiente. Te avisaremos por aquí en cuanto la revise."));
        }
        if (conversation.state() == ConversationState.ESPERANDO_PAGO) {
            save(conversation, conversation.state(), conversation.offeredOptions(), 0, now);
            return List.of(OutboundReply.text("Tu horario con " + conversation.doctorName()
                    + " está apartado mientras se confirma el anticipo. Te avisaremos por aquí en cuanto se registre el pago."));
        }
        if (isRestart(message.text())) {
            if (conversation.state() == ConversationState.ELEGIR_OPCION_MEDICO) {
                requests.declineOptions(conversation.clinicId(), conversation.requestId());
            }
            if (registration.handles(conversation.state())) {
                registration.discard(conversation.id());
            }
            return List.of(showMenu(reset(conversation), now));
        }
        if (registration.handles(conversation.state())) {
            // El alta captura texto libre (nombre, fecha, correo): no pasa por el interprete.
            return List.of(continueRegistration(conversation, message, now));
        }

        String optionId = resolveOption(conversation, message);
        if (optionId == null) {
            return List.of(unrecognized(conversation, now));
        }
        return List.of(transition(conversation, optionId, now));
    }

    /**
     * Solo reacciona si la conversacion sigue esperando exactamente esa solicitud: el evento viaja por
     * el outbox (al menos una vez), y una repeticion o un evento viejo no debe mover nada.
     */
    @Override
    public Optional<PatientNotification> onRequestResolved(AppointmentRequestResolvedEvent event) {
        Optional<Conversation> waiting = conversations.findById(event.conversationId())
                .filter(conversation -> event.requestId().equals(conversation.requestId()))
                .filter(conversation -> awaitsOutcome(conversation, event.outcome()));
        if (waiting.isEmpty()) {
            return Optional.empty();
        }
        Conversation conversation = waiting.get();
        LocalDateTime now = LocalDateTime.now(clock);
        OutboundReply reply = switch (event.outcome()) {
            case BOOKED -> confirm(conversation, event.start(), now);
            case REJECTED -> offerSlots(conversation, conversation.doctorStaffId(), conversation.doctorName(), now,
                    rejectionText(conversation, event.reason()));
            case OPTIONS_PROPOSED -> offerProposal(conversation, event.options(), now);
            case EXPIRED -> showMenuWith(reset(conversation), now, expirationText(conversation, event));
            case PAYMENT_REQUIRED -> awaitPayment(conversation, doctorLabel(event), event.start(), event.depositCents(), now);
        };
        return Optional.of(new PatientNotification(conversation.clinicId(), conversation.phone(), reply));
    }

    private static boolean awaitsOutcome(Conversation conversation, Outcome outcome) {
        return conversation.state() == ConversationState.ESPERANDO_MEDICO
                || (conversation.state() == ConversationState.ESPERANDO_PAGO && outcome != Outcome.PAYMENT_REQUIRED
                && outcome != Outcome.OPTIONS_PROPOSED && outcome != Outcome.REJECTED)
                || (outcome == Outcome.EXPIRED && conversation.state() == ConversationState.ELEGIR_OPCION_MEDICO);
    }

    private static String doctorLabel(AppointmentRequestResolvedEvent event) {
        return event.doctorName() == null || event.doctorName().isBlank() ? "El médico" : event.doctorName();
    }

    /**
     * El anticipo esta pendiente (C-3): la cita no existe todavia y no se le confirma al paciente. La solicitud
     * sigue viva en la conversacion para que la confirmacion posterior (A5) llegue aqui.
     */
    private OutboundReply awaitPayment(Conversation conversation, String doctor, LocalDateTime start, Long depositCents,
                                       LocalDateTime now) {
        save(conversation, ConversationState.ESPERANDO_PAGO, List.of(), 0, now);
        String when = start == null ? "horario que pediste" : startLabel(start);
        return OutboundReply.text(doctor + " aceptó tu solicitud del " + when + ". Para reservar el horario necesitas pagar un "
                + "anticipo de " + MoneyLabel.mxn(depositCents == null ? 0 : depositCents) + ". Te enviamos aquí las instrucciones "
                + "de pago; el horario se agenda en cuanto recibamos el pago.");
    }

    // ---- entrada ----------------------------------------------------------------------------

    /**
     * Mientras hay una solicitud abierta (esperando al medico o eligiendo entre sus opciones) la
     * conversacion no vence por inactividad: la solicitud tiene su propio plazo de 24 h.
     */
    private Optional<Conversation> expireIfIdle(Conversation conversation, LocalDateTime now) {
        boolean requestOpen = conversation.state() == ConversationState.ESPERANDO_MEDICO
                || conversation.state() == ConversationState.ESPERANDO_PAGO
                || conversation.state() == ConversationState.ELEGIR_OPCION_MEDICO;
        boolean idle = !requestOpen && conversation.lastActivityAt().plus(IDLE_TIMEOUT).isBefore(now);
        if (!idle) {
            return Optional.of(conversation);
        }
        save(conversation, ConversationState.EXPIRADA, List.of(), conversation.unrecognizedCount(), conversation.lastActivityAt());
        return Optional.empty();
    }

    private String resolveOption(Conversation conversation, InboundMessage message) {
        if (message.selectedOptionId() != null) {
            return isOffered(conversation, message.selectedOptionId()) ? message.selectedOptionId() : null;
        }
        if (message.text() == null || message.text().isBlank() || conversation.offeredOptions().isEmpty()) {
            return null;
        }
        try {
            return interpreter.interpret(conversation.clinicId(), message.text(), conversation.offeredOptions())
                    .filter(optionId -> isOffered(conversation, optionId))
                    .orElse(null);
        } catch (RuntimeException exception) {
            return null;
        }
    }

    private static boolean isOffered(Conversation conversation, String optionId) {
        return conversation.offeredOptions().stream().anyMatch(option -> option.id().equals(optionId));
    }

    private OutboundReply unrecognized(Conversation conversation, LocalDateTime now) {
        int count = conversation.unrecognizedCount() + 1;
        save(conversation, conversation.state(), conversation.offeredOptions(), count, now);
        String text = count >= MAX_UNRECOGNIZED
                ? "No logré entenderte. Puedes elegir una de las opciones o, si lo prefieres, comunícate con la clínica."
                : "No entendí tu respuesta. Elige una de las opciones:";
        return new OutboundReply(text, conversation.offeredOptions());
    }

    // ---- transiciones -----------------------------------------------------------------------

    private OutboundReply transition(Conversation conversation, String optionId, LocalDateTime now) {
        return switch (conversation.state()) {
            case ELEGIR_PACIENTE -> showMenu(withPatient(conversation, optionId), now);
            case MENU -> fromMenu(conversation, optionId, now);
            case ELEGIR_MEDICO -> chooseDoctor(conversation, optionId, now);
            case ELEGIR_CUPO -> submitRequest(conversation, optionId, now);
            case ELEGIR_OPCION_MEDICO -> chooseProposedOption(conversation, optionId, now);
            default -> unrecognized(conversation, now);
        };
    }

    private OutboundReply identify(Conversation conversation, LocalDateTime now) {
        List<PatientContact> found = patients.findByPhone(conversation.clinicId(), conversation.phone());
        if (found.isEmpty()) {
            // Numero que no es paciente (CU-4): puede pedir informacion o registrarse para agendar.
            return showMenu(conversation, now);
        }
        if (found.size() == 1) {
            PatientContact patient = found.get(0);
            return showMenu(copy(conversation, conversation.state(), patient.patientId(), patient.displayName(),
                    null, null, List.of(), 0, now), now);
        }
        List<ConversationOption> options = found.stream().limit(MAX_OPTIONS)
                .map(patient -> new ConversationOption(PATIENT_PREFIX + patient.patientId(), patient.displayName()))
                .toList();
        save(conversation, ConversationState.ELEGIR_PACIENTE, options, 0, now);
        return new OutboundReply("Hola. ¿Para quién es la cita?", options);
    }

    private OutboundReply showMenu(Conversation conversation, LocalDateTime now) {
        save(conversation, ConversationState.MENU, MENU_OPTIONS, 0, now);
        if (conversation.patientId() == null) {
            String clinicName = clinicInfo.find(conversation.clinicId()).map(ClinicInfo::name).orElse("la clínica");
            return new OutboundReply("Hola, gracias por escribir a " + clinicName + ". ¿En qué te podemos ayudar?",
                    MENU_OPTIONS);
        }
        return new OutboundReply("Hola, " + conversation.patientName() + ". ¿Qué deseas hacer?", MENU_OPTIONS);
    }

    private OutboundReply fromMenu(Conversation conversation, String optionId, LocalDateTime now) {
        if (CLINIC_INFO.equals(optionId)) {
            return clinicInformation(conversation, now);
        }
        if (conversation.patientId() == null) {
            String privacyNotice = clinicInfo.find(conversation.clinicId()).map(ClinicInfo::privacyNoticeUrl).orElse(null);
            return registration.start(conversation, privacyNotice);
        }
        return offerDoctors(conversation, now, null);
    }

    /** Datos reales de la clinica, sin IA: si algo falta, simplemente no se dice. */
    private OutboundReply clinicInformation(Conversation conversation, LocalDateTime now) {
        save(conversation, ConversationState.MENU, MENU_OPTIONS, 0, now);
        String info = clinicInfo.find(conversation.clinicId())
                .map(ClinicInfoMessage::format)
                .orElse("Por ahora no tengo los datos de la clínica a la mano.");
        return new OutboundReply(info + "\n\n¿Te ayudo con algo más?", MENU_OPTIONS);
    }

    private OutboundReply continueRegistration(Conversation conversation, InboundMessage message, LocalDateTime now) {
        NewPatientRegistration.Step step = registration.onMessage(conversation, message);
        return switch (step) {
            case NewPatientRegistration.Reply reply -> reply.reply();
            case NewPatientRegistration.Declined declined ->
                    showMenuWith(reset(conversation), now, "Entendido, no guardamos ningún dato.");
            case NewPatientRegistration.Registered registered -> offerDoctors(registered.conversation(), now,
                    "Gracias, " + registered.firstName() + ". Ya quedaste registrado como paciente.");
        };
    }

    private OutboundReply offerDoctors(Conversation conversation, LocalDateTime now, String prefix) {
        Optional<DoctorContact> last = doctors.lastDoctorOf(conversation.clinicId(), conversation.patientId());
        if (last.isEmpty()) {
            return listDoctors(conversation, now, prefix);
        }
        List<ConversationOption> options = List.of(
                new ConversationOption(LAST_DOCTOR, "Con " + last.get().displayName()),
                new ConversationOption(SHOW_DOCTORS, "Ver médicos de la clínica"));
        save(conversation, ConversationState.ELEGIR_MEDICO, options, 0, now);
        return new OutboundReply(withPrefix(prefix, "¿Con qué médico quieres tu cita?"), options);
    }

    private OutboundReply listDoctors(Conversation conversation, LocalDateTime now, String prefix) {
        List<ConversationOption> options = doctors.listDoctors(conversation.clinicId()).stream().limit(MAX_OPTIONS)
                .map(doctor -> new ConversationOption(DOCTOR_PREFIX + doctor.staffId(), doctor.displayName()))
                .toList();
        if (options.isEmpty()) {
            return showMenuWith(conversation, now, "Por ahora la clínica no tiene médicos disponibles para agendar.");
        }
        save(conversation, ConversationState.ELEGIR_MEDICO, options, 0, now);
        return new OutboundReply(withPrefix(prefix, "Elige al médico:"), options);
    }

    private OutboundReply chooseDoctor(Conversation conversation, String optionId, LocalDateTime now) {
        if (SHOW_DOCTORS.equals(optionId)) {
            return listDoctors(conversation, now, null);
        }
        if (LAST_DOCTOR.equals(optionId)) {
            Optional<DoctorContact> last = doctors.lastDoctorOf(conversation.clinicId(), conversation.patientId());
            if (last.isEmpty()) {
                return listDoctors(conversation, now, null);
            }
            return offerSlots(conversation, last.get().staffId(), last.get().displayName(), now, null);
        }
        UUID doctorId = UUID.fromString(optionId.substring(DOCTOR_PREFIX.length()));
        return offerSlots(conversation, doctorId, labelOf(conversation, optionId), now, null);
    }

    private OutboundReply offerSlots(Conversation conversation, UUID doctorId, String doctorName,
                                     LocalDateTime now, String prefix) {
        List<AvailableSlot> available = slots.availableSlots(conversation.clinicId(), doctorId,
                now.toLocalDate(), SLOT_SEARCH_DAYS, MAX_OPTIONS);
        if (available.isEmpty()) {
            return listDoctors(conversation, now, withPrefix(prefix,
                    doctorName + " no tiene horarios disponibles en los próximos " + SLOT_SEARCH_DAYS + " días."));
        }
        List<ConversationOption> options = available.stream()
                .map(slot -> new ConversationOption(slotId(slot), slotLabel(slot)))
                .toList();
        Conversation withDoctor = copy(conversation, ConversationState.ELEGIR_CUPO, conversation.patientId(),
                conversation.patientName(), doctorId, doctorName, options, 0, now);
        conversations.save(withDoctor);
        return new OutboundReply(withPrefix(prefix, "Estos son los horarios disponibles con " + doctorName + ":"), options);
    }

    private OutboundReply submitRequest(Conversation conversation, String optionId, LocalDateTime now) {
        AvailableSlot slot = parseSlot(optionId);
        UUID requestId;
        try {
            requestId = requests.submit(new NewAppointmentRequest(conversation.clinicId(), conversation.id(),
                    conversation.patientId(), conversation.doctorStaffId(), slot.start(), slot.end(), conversation.phone(),
                    conversation.patientName(), conversation.doctorName()));
        } catch (SlotNoLongerAvailableException exception) {
            return offerSlots(conversation, conversation.doctorStaffId(), conversation.doctorName(), now,
                    "Ese horario ya no está disponible.");
        }
        conversations.save(new Conversation(conversation.id(), conversation.clinicId(), conversation.phone(),
                ConversationState.ESPERANDO_MEDICO, conversation.patientId(), conversation.patientName(),
                conversation.doctorStaffId(), conversation.doctorName(), requestId, List.of(), 0,
                conversation.createdAt(), now));
        return OutboundReply.text("Listo. Enviamos tu solicitud para el " + labelOf(conversation, optionId)
                + " a " + conversation.doctorName() + ". Te avisaremos por aquí en cuanto la revise.");
    }

    // ---- respuesta del medico ---------------------------------------------------------------

    private OutboundReply confirm(Conversation conversation, LocalDateTime start, LocalDateTime now) {
        save(conversation, ConversationState.CERRADA, List.of(), 0, now);
        return OutboundReply.text("¡Listo! Tu cita con " + conversation.doctorName() + " quedó confirmada para el "
                + startLabel(start) + ".");
    }

    private OutboundReply offerProposal(Conversation conversation, List<AvailableSlot> proposed, LocalDateTime now) {
        List<ConversationOption> options = new ArrayList<>(proposed.stream().limit(MAX_OPTIONS - 1)
                .map(slot -> new ConversationOption(slotId(slot), slotLabel(slot)))
                .toList());
        options.add(new ConversationOption(DECLINE_OPTIONS, "Ninguno me funciona"));
        save(conversation, ConversationState.ELEGIR_OPCION_MEDICO, options, 0, now);
        return new OutboundReply(conversation.doctorName()
                + " no puede atenderte en ese horario, pero te propone estas opciones:", options);
    }

    /**
     * Una opcion propuesta por el medico ya esta aprobada: elegirla agenda la cita directo, salvo que la politica
     * exija anticipo (C-3): entonces no hay cita y la conversacion espera el pago.
     */
    private OutboundReply chooseProposedOption(Conversation conversation, String optionId, LocalDateTime now) {
        if (DECLINE_OPTIONS.equals(optionId)) {
            requests.declineOptions(conversation.clinicId(), conversation.requestId());
            return showMenuWith(reset(conversation), now, "Entendido, descartamos las opciones propuestas.");
        }
        AvailableSlot slot = parseSlot(optionId);
        ChoiceResult result;
        try {
            result = requests.choose(conversation.clinicId(), conversation.requestId(), slot.start(), slot.end());
        } catch (SlotNoLongerAvailableException taken) {
            return dropTakenOption(conversation, optionId, now);
        }
        if (result.paymentRequired()) {
            save(conversation, ConversationState.ESPERANDO_PAGO, List.of(), 0, now);
            return OutboundReply.text("Apartamos tu horario del " + startLabel(slot.start()) + " con " + conversation.doctorName()
                    + ". Para confirmarlo necesitas pagar un anticipo; te enviamos aquí las instrucciones de pago en un momento. "
                    + "El horario se agenda en cuanto recibamos el pago.");
        }
        return confirm(conversation, slot.start(), now);
    }

    private OutboundReply dropTakenOption(Conversation conversation, String optionId, LocalDateTime now) {
        List<ConversationOption> remaining = conversation.offeredOptions().stream()
                .filter(option -> !option.id().equals(optionId))
                .toList();
        if (remaining.stream().noneMatch(option -> option.id().startsWith(SLOT_PREFIX))) {
            requests.declineOptions(conversation.clinicId(), conversation.requestId());
            return showMenuWith(reset(conversation), now, "Ese horario ya no está disponible y no quedan otras opciones.");
        }
        save(conversation, conversation.state(), remaining, 0, now);
        return new OutboundReply("Ese horario ya no está disponible. Elige otra opción:", remaining);
    }

    private static String rejectionText(Conversation conversation, String reason) {
        return conversation.doctorName() + " no puede atenderte en ese horario"
                + (reason == null ? "" : " (" + reason + ")") + ".";
    }

    private static String expirationText(Conversation conversation, AppointmentRequestResolvedEvent event) {
        if (conversation.state() == ConversationState.ESPERANDO_PAGO || event.depositCents() != null) {
            return "No recibimos el anticipo a tiempo y tu solicitud con " + conversation.doctorName() + " venció.";
        }
        return conversation.state() == ConversationState.ELEGIR_OPCION_MEDICO
                ? "Las opciones que te propuso " + conversation.doctorName() + " vencieron."
                : conversation.doctorName() + " no respondió a tiempo y tu solicitud venció.";
    }

    private OutboundReply showMenuWith(Conversation conversation, LocalDateTime now, String prefix) {
        OutboundReply menu = showMenu(conversation, now);
        return new OutboundReply(prefix + " " + menu.text(), menu.options());
    }

    // ---- utilidades -------------------------------------------------------------------------

    private Conversation withPatient(Conversation conversation, String optionId) {
        UUID patientId = UUID.fromString(optionId.substring(PATIENT_PREFIX.length()));
        return copy(conversation, conversation.state(), patientId, labelOf(conversation, optionId),
                null, null, conversation.offeredOptions(), 0, conversation.lastActivityAt());
    }

    private static Conversation reset(Conversation conversation) {
        return copy(conversation, conversation.state(), conversation.patientId(), conversation.patientName(),
                null, null, List.of(), 0, conversation.lastActivityAt());
    }

    private void save(Conversation conversation, ConversationState state, List<ConversationOption> options,
                      int unrecognizedCount, LocalDateTime now) {
        conversations.save(copy(conversation, state, conversation.patientId(), conversation.patientName(),
                conversation.doctorStaffId(), conversation.doctorName(), options, unrecognizedCount, now));
    }

    private static Conversation copy(Conversation conversation, ConversationState state, UUID patientId, String patientName,
                                     UUID doctorId, String doctorName, List<ConversationOption> options,
                                     int unrecognizedCount, LocalDateTime now) {
        return new Conversation(conversation.id(), conversation.clinicId(), conversation.phone(), state,
                patientId, patientName, doctorId, doctorName, conversation.requestId(), options, unrecognizedCount,
                conversation.createdAt(), now);
    }

    private static String labelOf(Conversation conversation, String optionId) {
        return conversation.offeredOptions().stream()
                .filter(option -> option.id().equals(optionId))
                .map(ConversationOption::label)
                .findFirst()
                .orElse("");
    }

    private static String withPrefix(String prefix, String text) {
        return prefix == null ? text : prefix + " " + text;
    }

    static boolean isRestart(String text) {
        if (text == null) {
            return false;
        }
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .replaceAll("[^\\p{L}\\p{N} ]", "")
                .trim()
                .toLowerCase(Locale.ROOT);
        return RESTART_WORDS.contains(normalized);
    }

    static String slotId(AvailableSlot slot) {
        return SLOT_PREFIX + slot.start() + "|" + slot.end();
    }

    static AvailableSlot parseSlot(String optionId) {
        String[] range = optionId.substring(SLOT_PREFIX.length()).split("\\|");
        return new AvailableSlot(LocalDateTime.parse(range[0]), LocalDateTime.parse(range[1]));
    }

    private static String slotLabel(AvailableSlot slot) {
        return startLabel(slot.start());
    }

    private static String startLabel(LocalDateTime start) {
        return SlotLabel.of(start);
    }
}
