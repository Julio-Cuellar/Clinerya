package com.jclinical.automation.infra.adapters.out.crossmodule;

import com.jclinical.automation.domain.model.AppointmentRequest;
import com.jclinical.automation.domain.ports.out.DepositDecisionPort;
import com.jclinical.automation.domain.ports.out.TreatmentCatalogPort;
import com.jclinical.automation.domain.ports.out.TreatmentCatalogPort.CatalogTreatment;
import com.jclinical.core.notifications.NotificationPublisherPort;
import com.jclinical.core.notifications.NotificationPublisherPort.NotificationCommand;
import com.jclinical.core.payments.DepositQuotePort;
import com.jclinical.core.payments.DepositQuoteResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;
import java.util.UUID;

/**
 * Adaptador real de {@link DepositDecisionPort} (A3, CLINYA-74, I2): el anticipo es lo que cotiza la politica de la
 * clinica a traves del contrato publico {@link DepositQuotePort} de core; Automation no conoce clases de Payments.
 * <p>
 * El total del servicio sale del catalogo de tratamientos (precio fijo, nunca el texto del paciente ni la salida del
 * LLM) y se convierte una sola vez a centavos aqui, en la frontera con el catalogo (que publica pesos). Ningun otro
 * dato de la solicitud, incluido un {@code depositCents} que ya traiga, influye en el monto.
 * <p>
 * Casos sin anticipo: el total se desconoce (sin servicio, servicio fuera del catalogo o sin precio fijo: no se
 * inventa un monto) y los resultados {@code NOT_REQUIRED}; los resultados {@code EXCEEDS_LIMIT} y
 * {@code NOT_CONFIGURED} tambien son «sin anticipo» pero ademas avisan a la clinica para revision (§10). El aviso
 * no lleva datos del paciente ni montos, es idempotente por solicitud ({@code sourceKey}) y su fallo nunca cambia la
 * decision. Un fallo inesperado de la cotizacion se propaga: no debe confundirse con «sin anticipo».
 * <p>
 * Sin efectos propios salvo el aviso; sin zona horaria. Se invoca dentro de la transaccion que mueve la solicitud.
 */
public class QuotedDepositDecisionAdapter implements DepositDecisionPort {

    private static final Logger log = LoggerFactory.getLogger(QuotedDepositDecisionAdapter.class);
    private static final String SOURCE_MODULE = "AUTOMATION";

    private final DepositQuotePort quotes;
    private final TreatmentCatalogPort catalog;
    private final NotificationPublisherPort notices;

    /** @param notices destino del aviso a revision; {@code null} deja solo el registro en el log */
    public QuotedDepositDecisionAdapter(DepositQuotePort quotes, TreatmentCatalogPort catalog,
                                        NotificationPublisherPort notices) {
        this.quotes = Objects.requireNonNull(quotes, "quotes");
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.notices = notices;
    }

    @Override
    public DepositDecision decide(AppointmentRequest request) {
        Long totalCents = serviceTotalCents(request);
        if (totalCents == null) {
            return DepositDecision.NONE;
        }
        DepositQuoteResult quote = quotes.quote(request.clinicId(), totalCents);
        if (quote.needsReview()) {
            notifyReview(request, quote);
            return DepositDecision.NONE;
        }
        return quote.requiresDeposit() ? new DepositDecision(quote.amountCents()) : DepositDecision.NONE;
    }

    /** Precio fijo del servicio en centavos (mitad hacia arriba), o {@code null} si no se conoce con certeza. */
    private Long serviceTotalCents(AppointmentRequest request) {
        UUID serviceId = request.serviceId();
        if (serviceId == null) {
            return null;
        }
        return catalog.activeTreatments(request.clinicId()).stream()
                .filter(treatment -> serviceId.equals(treatment.id()))
                .findFirst()
                .filter(CatalogTreatment::fixedPrice)
                .map(CatalogTreatment::price)
                .filter(price -> price != null && price.signum() > 0)
                .map(QuotedDepositDecisionAdapter::toCents)
                .orElse(null);
    }

    private static long toCents(BigDecimal pesos) {
        return pesos.movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact();
    }

    private void notifyReview(AppointmentRequest request, DepositQuoteResult quote) {
        boolean overLimit = quote.outcome() == DepositQuoteResult.Outcome.EXCEEDS_LIMIT;
        log.warn("Anticipo no cobrable ({}); la solicitud {} de la clinica {} sigue sin anticipo hasta su revision",
                quote.outcome(), request.id(), request.clinicId());
        if (notices == null) {
            return;
        }
        String message = overLimit
                ? "El anticipo que exige la política de la clínica supera el límite de cobro vigente: la solicitud "
                  + "se tramitó sin anticipo. Revisa la política de anticipo."
                : "La política de la clínica exige anticipo pero no hay una cuenta de cobro activa o su configuración "
                  + "es inválida: la solicitud se tramitó sin anticipo. Revisa la cuenta y la política de anticipo.";
        try {
            notices.publish(new NotificationCommand(request.clinicId(), SOURCE_MODULE,
                    "DEPOSIT_REVIEW_" + request.id(), "WARNING", "Anticipo no aplicado, requiere revisión", message,
                    null, null));
        } catch (RuntimeException failure) {
            log.warn("No se pudo publicar el aviso de revision de anticipo de la solicitud {}: {}", request.id(),
                    failure.getClass().getSimpleName());
        }
    }
}
