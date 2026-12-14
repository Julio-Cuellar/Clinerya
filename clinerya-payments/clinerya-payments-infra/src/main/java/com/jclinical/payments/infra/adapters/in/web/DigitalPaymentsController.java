package com.jclinical.payments.infra.adapters.in.web;

import com.jclinical.core.security.ClinicAccessDeniedException;
import com.jclinical.payments.domain.digital.*;
import com.jclinical.payments.domain.intent.PaymentIntentStatus;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.ResponseStatus;

import java.security.Principal;
import java.time.Instant;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** API de solo lectura de pagos digitales; los importes se expresan en centavos y las fechas en UTC. */
@RestController
@ConditionalOnProperty(prefix = "app.payments.digital", name = "enabled", havingValue = "true", matchIfMissing = true)
@RequestMapping("/api/v1/clinics/{clinicId}/payments/digital")
public class DigitalPaymentsController {
    private final DigitalPaymentsQueryService queries;
    private final PeySettingsController.ActingUserResolver users;

    public DigitalPaymentsController(DigitalPaymentsQueryService queries, PeySettingsController.ActingUserResolver users) {
        this.queries = queries;
        this.users = users;
    }

    @GetMapping
    public DigitalPaymentsPage list(@PathVariable UUID clinicId, Principal principal,
            @RequestParam(required = false) String status, @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to, @RequestParam(required = false) Long minAmountCents,
            @RequestParam(required = false) Long maxAmountCents, @RequestParam(required = false) UUID patientId,
            @RequestParam(required = false) UUID requestId, @RequestParam(defaultValue = "false") boolean onlyErrors,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return queries.list(users.resolve(principal), clinicId, new DigitalPaymentsFilter(parseStatuses(status), from, to,
                minAmountCents, maxAmountCents, patientId, requestId, onlyErrors, page, size));
    }

    @GetMapping("/summary")
    public SummaryResponse summary(@PathVariable UUID clinicId, Principal principal) {
        DigitalPaymentsSummary summary = queries.summary(users.resolve(principal), clinicId);
        return new SummaryResponse(summary.byStatus(), summary.readyJobs(), summary.inFlightJobs(),
                summary.oldestReadyAge().getSeconds(), summary.openCases());
    }

    @GetMapping("/{intentId}")
    public DigitalPaymentDetail detail(@PathVariable UUID clinicId, @PathVariable UUID intentId, Principal principal) {
        return queries.detail(users.resolve(principal), clinicId, intentId);
    }

    @ExceptionHandler(ClinicAccessDeniedException.class)
    @ResponseStatus(HttpStatus.FORBIDDEN)
    public Map<String, String> forbidden(ClinicAccessDeniedException exception) {
        return Map.of("error", exception.getMessage());
    }

    @ExceptionHandler(DigitalPaymentNotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public Map<String, String> notFound(DigitalPaymentNotFoundException exception) {
        return Map.of("error", exception.getMessage());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Map<String, String> badRequest(IllegalArgumentException exception) {
        return Map.of("error", exception.getMessage() == null ? "El filtro no es válido." : exception.getMessage());
    }

    private static Set<PaymentIntentStatus> parseStatuses(String value) {
        if (value == null || value.isBlank()) return Set.of();
        EnumSet<PaymentIntentStatus> statuses = EnumSet.noneOf(PaymentIntentStatus.class);
        Arrays.stream(value.split(",", -1)).map(String::trim).forEach(token -> {
            if (token.isEmpty()) throw new IllegalArgumentException("El filtro de estado contiene un valor vacío.");
            try {
                statuses.add(PaymentIntentStatus.valueOf(token));
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException("El estado de pago no es válido: " + token);
            }
        });
        return Set.copyOf(statuses);
    }

    public record SummaryResponse(Map<PaymentIntentStatus, Long> byStatus, long readyJobs, long inFlightJobs,
                                  long oldestReadyAgeSeconds, long openCases) { }
}
