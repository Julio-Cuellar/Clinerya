package com.jclinical.payments.domain.digital;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class PaymentFailureCausesTest {
    @Test
    void mapsPeyHttpCauseAndKnownFailureReasonsToSpanish() {
        assertEquals("Pey limitó las solicitudes (HTTP 429)", PaymentFailureCauses.describe("PEY_RATE_LIMITED", 429));
        assertEquals("Pey rechazó la solicitud (HTTP 400)", PaymentFailureCauses.describe("PEY_BAD_REQUEST", 400));
        assertEquals("La emisión quedó sin confirmar; requiere conciliación", PaymentFailureCauses.describe("UNKNOWN_UNRESOLVED", null));
        assertEquals("La solicitud ya no podía aceptarse a tiempo", PaymentFailureCauses.describe("ACCEPTANCE_DEADLINE_EXPIRED", null));
        assertNull(PaymentFailureCauses.describe(null, null));
    }

    @Test
    void includesHttpForKnownFailureReasonWhenAvailable() {
        assertEquals("Pey no confirmó el resultado (HTTP 503)", PaymentFailureCauses.describe("PEY_UNKNOWN", 503));
    }

    @Test
    void mapsEveryPeyEvidenceCodeAndUsesSafeFallbackForUnrecognizedValues() {
        assertEquals("Pey rechazó la solicitud (HTTP 400)", PaymentFailureCauses.describe("PEY_BAD_REQUEST", 400));
        assertEquals("Pey reportó un error del servidor (HTTP 502)", PaymentFailureCauses.describe("PEY_SERVER_ERROR", 502));
        assertEquals("Pey rechazó la autenticación (HTTP 403)", PaymentFailureCauses.describe("PEY_UNAUTHORIZED", 403));
        assertEquals("Pey no respondió a tiempo", PaymentFailureCauses.describe("PEY_TIMEOUT", null));
        assertEquals("No se pudo completar la comunicación con Pey", PaymentFailureCauses.describe("PEY_IO_ERROR", null));
        assertEquals("La consulta a Pey fue interrumpida", PaymentFailureCauses.describe("PEY_INTERRUPTED", null));
        assertEquals("Pey respondió con datos incompletos", PaymentFailureCauses.describe("PEY_UNREADABLE_2XX", null));
        assertEquals("Pey respondió con un estado no esperado", PaymentFailureCauses.describe("PEY_OTHER_STATUS", null));
        assertEquals("El pago requiere revisión", PaymentFailureCauses.describe("UNRECOGNIZED", null));
        assertNull(PaymentFailureCauses.describe(" ", null));
        assertEquals("La evaluación antifraude marcó el pago para revisión", PaymentFailureCauses.describe("FRAUD_REVIEW", null));
        assertEquals("La evaluación antifraude bloqueó el pago", PaymentFailureCauses.describe("FRAUD_BLOCK", null));
        assertEquals("No se encontró una transacción primaria", PaymentFailureCauses.describe("NO_PRIMARY_TRANSACTION", null));
        assertEquals("El monto del pago no coincide con el esperado", PaymentFailureCauses.describe("AMOUNT_MISMATCH", null));
        assertEquals("El horario de la cita ya no está disponible", PaymentFailureCauses.describe("SLOT_LOST", null));
        assertEquals("El pago fue identificado como duplicado", PaymentFailureCauses.describe("DUPLICATE", null));
        assertEquals("El pago llegó fuera del plazo esperado", PaymentFailureCauses.describe("LATE", null));
        assertEquals("El pago llegó después de cancelar la cita", PaymentFailureCauses.describe("LATE_CANCELLED", null));
        assertEquals("No se pudo determinar el monto pagado", PaymentFailureCauses.describe("AMOUNT_UNKNOWN", null));
        assertEquals("No se pudo determinar la fecha del pago", PaymentFailureCauses.describe("PAID_AT_UNKNOWN", null));
        assertEquals("No se pudo determinar la moneda del pago", PaymentFailureCauses.describe("CURRENCY_UNKNOWN", null));
    }
}
