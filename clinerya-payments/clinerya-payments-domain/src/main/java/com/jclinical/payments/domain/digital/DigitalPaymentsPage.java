package com.jclinical.payments.domain.digital;

import java.util.List;

/** Página de resultados: {@code total} es el conteo con los mismos filtros, sin paginar. */
public record DigitalPaymentsPage(List<DigitalPaymentRow> rows, long total, int page, int size) {
    public DigitalPaymentsPage {
        rows = List.copyOf(rows);
    }
}
