package com.jclinical.payments.domain.jobs;

import java.time.Instant;

/**
 * Cuantos intents hay en un estado y desde cuando esta el mas antiguo ({@code min(updated_at)}, UTC; {@code null} si
 * no hay ninguno).
 */
public record StatusStat(long count, Instant oldestUpdatedAt) {
}
