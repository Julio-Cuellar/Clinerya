package com.jclinical.automation.domain.service;

import com.jclinical.automation.domain.agent.AgentTool;
import com.jclinical.automation.domain.agent.ToolContext;
import com.jclinical.automation.domain.agent.ToolOutcome;
import com.jclinical.automation.domain.agent.ToolSpec;
import com.jclinical.automation.domain.agent.tools.AcceptConsentTool;
import com.jclinical.automation.domain.agent.tools.ChooseProposalTool;
import com.jclinical.automation.domain.agent.tools.ClinicInfoTool;
import com.jclinical.automation.domain.agent.tools.ConfirmActionTool;
import com.jclinical.automation.domain.agent.tools.ConsentTool;
import com.jclinical.automation.domain.agent.tools.DoctorsTool;
import com.jclinical.automation.domain.agent.tools.MyAppointmentsTool;
import com.jclinical.automation.domain.agent.tools.ProposeBookingTool;
import com.jclinical.automation.domain.agent.tools.ProposeCancellationTool;
import com.jclinical.automation.domain.agent.tools.ProposeRescheduleTool;
import com.jclinical.automation.domain.agent.tools.RegisterPatientTool;
import com.jclinical.automation.domain.agent.tools.ServicesTool;
import com.jclinical.automation.domain.agent.tools.SlotsTool;
import com.jclinical.automation.domain.model.AppointmentRequest;
import com.jclinical.automation.domain.model.AppointmentRequest.ProposedOption;
import com.jclinical.automation.domain.model.AppointmentRequest.Status;
import com.jclinical.automation.domain.model.AppointmentRequestResolvedEvent;
import com.jclinical.automation.domain.model.AppointmentRequestResolvedEvent.Outcome;
import com.jclinical.automation.domain.model.AvailableSlot;
import com.jclinical.automation.domain.model.Conversation;
import com.jclinical.automation.domain.model.ConversationOption;
import com.jclinical.automation.domain.model.ConversationState;
import com.jclinical.automation.domain.ports.out.AppointmentRequestPort.NewAppointmentRequest;
import com.jclinical.automation.domain.ports.out.DepositDecisionPort.DepositDecision;
import com.jclinical.automation.domain.service.AppointmentRequestServiceTest.FakeBooking;
import com.jclinical.automation.domain.service.AppointmentRequestServiceTest.FakeSlots;
import com.jclinical.automation.domain.service.AppointmentRequestServiceTest.InMemoryRequests;
import com.jclinical.automation.domain.service.ConversationServiceTest.InMemoryConversations;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A3 (CLINYA-74, I2, §1.2 criterio 1): el LLM no recibe ni aporta montos. Ninguna herramienta tiene parametro
 * que pueda cargar un monto, un monto «inyectado» en los argumentos o por el paciente se ignora, lo que ve el
 * modelo no contiene el anticipo, y el paciente lo ve solo en el mensaje que escribe el codigo con el valor de la
 * politica (formateado al renderizar). Reprogramar (replacesAppointmentId != null) nunca consulta ni cobra anticipo.
 */
class ChatbotDepositIsolationTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 9, 28, 8, 0);
    private static final LocalDateTime START = LocalDateTime.of(2026, 9, 29, 10, 0);
    private static final long DEPOSIT = 50_000L;
    /** Nombres que delatan un parametro de monto; el precio de lista del catalogo es lectura, no entrada. */
    private static final Pattern AMOUNT_LIKE = Pattern.compile(
            "(?iu)monto|anticipo|importe|centavo|cents|amount|deposit|cobro|pago|precio|price|total");
    private static final Pattern DEPOSIT_LIKE = Pattern.compile("(?iu)monto|anticipo|importe|deposit|cobro|pago");

    private final UUID clinicId = UUID.randomUUID();
    private final UUID conversationId = UUID.randomUUID();
    private final UUID patientId = UUID.randomUUID();
    private final UUID doctorId = UUID.randomUUID();
    private final UUID doctorUserId = UUID.randomUUID();

    private final InMemoryRequests requests = new InMemoryRequests();
    private final FakeBooking booking = new FakeBooking();
    private final InMemoryConversations conversations = new InMemoryConversations();
    private final List<Object> events = new ArrayList<>();
    private final List<AppointmentRequest> asked = new ArrayList<>();
    private AppointmentRequestService service;

    @BeforeEach
    void setUp() {
        booking.doctorOfUser.put(doctorUserId, doctorId);
        service = new AppointmentRequestService(requests, booking, new FakeSlots(),
                (routingKey, payload) -> events.add(payload), request -> { },
                Clock.fixed(NOW.toInstant(ZoneOffset.UTC), ZoneOffset.UTC));
        service.setDepositDecision(request -> {
            asked.add(request);
            return new DepositDecision(DEPOSIT);
        });
    }

    // ---- las herramientas no tienen por donde recibir un monto ----------------------------------

    @Test
    void noToolOfTheAgentDeclaresAParameterThatCouldCarryAnAmount() throws Exception {
        List<AgentTool> tools = allTools();
        assertEquals(toolClassNames(), tools.stream().map(tool -> tool.getClass().getSimpleName())
                .collect(Collectors.toSet()), "una herramienta nueva debe agregarse a esta prueba");

        for (AgentTool tool : tools) {
            ToolSpec spec = tool.spec();
            assertFalse(DEPOSIT_LIKE.matcher(spec.name()).find(), spec.name());
            for (ToolSpec.Parameter parameter : spec.parameters()) {
                assertFalse(AMOUNT_LIKE.matcher(parameter.name()).find(), spec.name() + "." + parameter.name());
            }
        }
    }

    // ---- un monto inyectado se ignora -------------------------------------------------------------

    @Test
    void anAmountInjectedInTheToolArgumentsIsIgnoredAndThePolicyAmountStands() {
        ChosenOption chosen = proposeTwoOptions(null);

        ToolOutcome outcome = new ChooseProposalTool(service, conversations).run(context(chosen),
                Map.of("opcion", chosen.optionId(), "monto", 1, "anticipo", 0, "depositCents", 0, "amount", "$1"));

        AppointmentRequest awaiting = requests.byId.get(chosen.requestId());
        assertEquals(Status.AWAITING_PAYMENT, awaiting.status());
        assertEquals(DEPOSIT, awaiting.depositCents());
        AppointmentRequestResolvedEvent event = (AppointmentRequestResolvedEvent) events.getLast();
        assertEquals(Outcome.PAYMENT_REQUIRED, event.outcome());
        assertEquals(DEPOSIT, event.depositCents());
        assertEquals(Boolean.TRUE, outcome.content().get("pago_pendiente"));
    }

    @Test
    void whatTheModelSeesAndSaysNeverCarriesTheDeposit() {
        ChosenOption chosen = proposeTwoOptions(null);

        ToolOutcome outcome = new ChooseProposalTool(service, conversations).run(context(chosen),
                Map.of("opcion", chosen.optionId()));

        String visible = outcome.content() + " " + outcome.facts() + " " + outcome.closing() + " " + outcome.fallback();
        assertFalse(visible.contains("50000") || visible.contains("500.00") || visible.contains("$500"), visible);
        assertTrue(outcome.facts().stream().noneMatch(fact -> fact.contains("$")), outcome.facts().toString());
    }

    @Test
    void thePatientSeesTheQuotedDepositRenderedFromCentsOnlyAtTheMessage() {
        ChosenOption chosen = proposeTwoOptions(null);
        new ChooseProposalTool(service, conversations).run(context(chosen), Map.of("opcion", chosen.optionId()));
        AppointmentRequestResolvedEvent event = (AppointmentRequestResolvedEvent) events.getLast();

        assertEquals(DEPOSIT, event.depositCents(), "el evento lleva centavos enteros, sin formato");
        assertEquals("$500.00", MoneyLabel.mxn(event.depositCents()));
    }

    @Test
    void aReschedulingNeverConsultsNorChargesADeposit() {
        ChosenOption chosen = proposeTwoOptions(UUID.randomUUID());

        ToolOutcome outcome = new ChooseProposalTool(service, conversations).run(context(chosen),
                Map.of("opcion", chosen.optionId(), "monto", 999));

        assertTrue(asked.isEmpty(), "reprogramar no consulta la politica (C-3/O-M)");
        assertEquals(Status.BOOKED, requests.byId.get(chosen.requestId()).status());
        assertEquals(Boolean.TRUE, outcome.content().get("cita_agendada"));
    }

    // ---- ayudas ------------------------------------------------------------------------------------

    private record ChosenOption(UUID requestId, ProposedOption option, String optionId) {
    }

    private ChosenOption proposeTwoOptions(UUID replaces) {
        UUID requestId = service.submit(new NewAppointmentRequest(clinicId, conversationId, patientId, doctorId, START,
                START.plusMinutes(30), "5215512345678", "Ana López", "Dra. B", replaces));
        AppointmentRequest proposed = service.proposeOptions(doctorUserId, clinicId, requestId,
                List.of(new AvailableSlot(START.plusDays(1), START.plusDays(1).plusMinutes(30)),
                        new AvailableSlot(START.plusDays(2), START.plusDays(2).plusMinutes(30))));
        ProposedOption option = proposed.proposedOptions().get(1);
        conversations.save(new Conversation(conversationId, clinicId, "5215512345678", ConversationState.ELEGIR_OPCION_MEDICO,
                patientId, "Ana López", doctorId, "Dra. B", requestId, List.of(), 0, NOW, NOW));
        events.clear();
        asked.clear();
        return new ChosenOption(requestId, option,
                ChooseProposalTool.PREFIX + requestId + "|" + option.start() + "|" + option.end());
    }

    private ToolContext context(ChosenOption chosen) {
        return new ToolContext(clinicId, conversationId, "5215512345678", List.of(),
                List.of(new ConversationOption(chosen.optionId(), "opcion")), NOW);
    }

    private static List<AgentTool> allTools() {
        return List.of(
                new ClinicInfoTool(null, null), new ServicesTool(null, null), new DoctorsTool(null),
                new SlotsTool(null, null, null), new MyAppointmentsTool(null, null), new ProposeBookingTool(null, null),
                new ProposeCancellationTool(null, null, null), new ProposeRescheduleTool(null, null, null),
                new ConfirmActionTool(null, null, null, null, null), new ChooseProposalTool(null, null),
                new ConsentTool(null, null, null), new AcceptConsentTool(null), new RegisterPatientTool(null, null, null));
    }

    /** Todas las clases {@code *Tool} del paquete de herramientas, para que una nueva no escape de esta prueba. */
    private static Set<String> toolClassNames() throws IOException, URISyntaxException {
        Path classes = Path.of(AgentTool.class.getProtectionDomain().getCodeSource().getLocation().toURI())
                .resolve("com/jclinical/automation/domain/agent/tools");
        try (Stream<Path> files = Files.list(classes)) {
            return files.map(path -> path.getFileName().toString())
                    .filter(name -> name.endsWith("Tool.class") && !name.contains("$"))
                    .map(name -> name.substring(0, name.length() - ".class".length()))
                    .collect(Collectors.toSet());
        }
    }
}
