package com.jclinical.payments.domain.review;

/** Resultado de abrir un caso de forma idempotente: el caso (nuevo o ya existente) y si se creó. */
public record CaseOpenResult(ReviewCase reviewCase, boolean created) {
}
