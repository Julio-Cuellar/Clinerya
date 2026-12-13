package com.jclinical.automation.infra.adapters.out.crossmodule;

import com.jclinical.automation.domain.model.AppointmentRequest;
import com.jclinical.automation.domain.ports.out.DepositDecisionPort.DepositDecision;
import com.jclinical.automation.domain.ports.out.TreatmentCatalogPort;
import com.jclinical.automation.domain.ports.out.TreatmentCatalogPort.CatalogTreatment;
import com.jclinical.core.notifications.NotificationPublisherPort;
import com.jclinical.core.notifications.NotificationPublisherPort.NotificationCommand;
import com.jclinical.core.payments.DepositQuotePort;
import com.jclinical.core.payments.DepositQuoteResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A3 (CLINYA-74): el anticipo sale de {@code quoteDeposit} (por el contrato público de core) sobre el precio del
 * catalogo; la solicitud, el paciente o el LLM no aportan monto, y lo que no se puede cobrar es «sin anticipo» +
 * aviso a revision, nunca un monto inventado.
 */
class QuotedDepositDecisionAdapterTest {

    private static final UUID CLINIC = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final UUID SERVICE = UUID.fromString("30000000-0000-0000-0000-000000000001");

    private final List<Object[]> quoteCalls = new ArrayList<>();
    private final List<NotificationCommand> notices = new ArrayList<>();
    private DepositQuoteResult nextQuote = DepositQuoteResult.notRequired();
    private RuntimeException quoteFailure;
    private RuntimeException noticeFailure;
    private List<CatalogTreatment> catalogContent;
    private QuotedDepositDecisionAdapter adapter;

    @BeforeEach
    void setUp() {
        catalogContent = List.of(new CatalogTreatment(SERVICE, "Consulta", "General", null, true,
                new BigDecimal("800.00"), 30));
        DepositQuotePort quotes = (clinicId, total) -> {
            quoteCalls.add(new Object[]{clinicId, total});
            if (quoteFailure != null) {
                throw quoteFailure;
            }
            return nextQuote;
        };
        TreatmentCatalogPort catalog = clinicId -> catalogContent;
        NotificationPublisherPort publisher = command -> {
            if (noticeFailure != null) {
                throw noticeFailure;
            }
            notices.add(command);
        };
        adapter = new QuotedDepositDecisionAdapter(quotes, catalog, publisher);
    }

    @Test
    void theDepositIsExactlyWhatTheClinicPolicyQuotedForTheCatalogPriceInCents() {
        nextQuote = DepositQuoteResult.required(15_000L);

        DepositDecision decision = adapter.decide(request(SERVICE, null));

        assertEquals(15_000L, decision.depositCents());
        assertTrue(decision.required());
        assertEquals(1, quoteCalls.size());
        assertEquals(CLINIC, quoteCalls.get(0)[0]);
        assertEquals(80_000L, quoteCalls.get(0)[1]);
        assertTrue(notices.isEmpty());
    }

    @Test
    void anAmountAlreadyCarriedByTheRequestIsIgnored() {
        nextQuote = DepositQuoteResult.required(15_000L);

        DepositDecision decision = adapter.decide(request(SERVICE, 999_999L));

        assertEquals(15_000L, decision.depositCents());
    }

    @Test
    void aPolicyWithoutDepositMeansNoDepositAndNoNotice() {
        nextQuote = DepositQuoteResult.notRequired();

        assertEquals(DepositDecision.NONE, adapter.decide(request(SERVICE, null)));
        assertTrue(notices.isEmpty());
    }

    @Test
    void theCatalogPriceIsConvertedToCentsRoundingHalfUp() {
        catalogContent = List.of(new CatalogTreatment(SERVICE, "Consulta", null, null, true,
                new BigDecimal("99.995"), 30));
        nextQuote = DepositQuoteResult.required(1L);

        adapter.decide(request(SERVICE, null));

        assertEquals(10_000L, quoteCalls.get(0)[1]);
    }

    @Test
    void anAmountOverTheCodiLimitIsNoDepositPlusAReviewNoticeNeverAnInventedAmount() {
        nextQuote = DepositQuoteResult.exceedsLimit();
        AppointmentRequest request = request(SERVICE, null);

        DepositDecision decision = adapter.decide(request);

        assertEquals(DepositDecision.NONE, decision);
        assertEquals(1, notices.size());
        NotificationCommand notice = notices.get(0);
        assertEquals(CLINIC, notice.clinicId());
        assertEquals("AUTOMATION", notice.sourceModule());
        assertEquals("DEPOSIT_REVIEW_" + request.id(), notice.sourceKey());
        assertTrue(notice.message().contains("límite"));
    }

    @Test
    void aClinicWithoutAChargeableAccountIsNoDepositPlusAReviewNotice() {
        nextQuote = DepositQuoteResult.notConfigured();

        assertEquals(DepositDecision.NONE, adapter.decide(request(SERVICE, null)));
        assertEquals(1, notices.size());
        assertTrue(notices.get(0).message().contains("cuenta"));
    }

    @Test
    void theReviewNoticeCarriesNoPatientDataOrAmounts() {
        nextQuote = DepositQuoteResult.exceedsLimit();

        adapter.decide(request(SERVICE, null));

        NotificationCommand notice = notices.get(0);
        String text = notice.title() + " " + notice.message() + " " + notice.sourceKey();
        assertFalse(text.contains("Ana Paciente"));
        assertFalse(text.contains("5215512345678"));
        assertFalse(text.contains("$"));
    }

    @Test
    void aFailingNoticeNeverTurnsIntoADepositOrABrokenDecision() {
        nextQuote = DepositQuoteResult.exceedsLimit();
        noticeFailure = new IllegalStateException("notificaciones caidas");

        assertEquals(DepositDecision.NONE, adapter.decide(request(SERVICE, null)));
    }

    @Test
    void withoutAServiceTheTotalIsUnknownSoNothingIsQuoted() {
        assertEquals(DepositDecision.NONE, adapter.decide(request(null, null)));
        assertTrue(quoteCalls.isEmpty());
    }

    @Test
    void aServiceMissingFromTheCatalogOrWithoutAFixedPriceIsNeverQuoted() {
        catalogContent = List.of();
        assertEquals(DepositDecision.NONE, adapter.decide(request(SERVICE, null)));

        catalogContent = List.of(new CatalogTreatment(SERVICE, "Consulta", null, null, false,
                new BigDecimal("800.00"), 30));
        assertEquals(DepositDecision.NONE, adapter.decide(request(SERVICE, null)));

        catalogContent = List.of(new CatalogTreatment(SERVICE, "Consulta", null, null, true, null, 30));
        assertEquals(DepositDecision.NONE, adapter.decide(request(SERVICE, null)));

        catalogContent = List.of(new CatalogTreatment(SERVICE, "Consulta", null, null, true, BigDecimal.ZERO, 30));
        assertEquals(DepositDecision.NONE, adapter.decide(request(SERVICE, null)));

        assertTrue(quoteCalls.isEmpty());
    }

    @Test
    void anUnexpectedQuoteFailurePropagatesInsteadOfBookingForFree() {
        quoteFailure = new IllegalStateException("base de datos caida");

        assertThrows(IllegalStateException.class, () -> adapter.decide(request(SERVICE, null)));
    }

    private AppointmentRequest request(UUID serviceId, Long depositCents) {
        LocalDateTime now = LocalDateTime.of(2026, 12, 12, 9, 0);
        return new AppointmentRequest(UUID.randomUUID(), CLINIC, UUID.randomUUID(), UUID.randomUUID(), "Ana Paciente",
                "5215512345678", UUID.randomUUID(), "Dra. B", now.plusDays(1), now.plusDays(1).plusMinutes(30),
                UUID.randomUUID(), AppointmentRequest.Status.PENDING, List.of(), null, null, now, null, null, serviceId,
                null, false, null, 0, depositCents);
    }
}
