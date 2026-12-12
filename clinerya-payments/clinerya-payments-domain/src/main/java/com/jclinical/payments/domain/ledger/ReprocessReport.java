package com.jclinical.payments.domain.ledger;

import java.util.List;

/**
 * Resumen de un reproceso de la bandeja. Gate-P exige que no queden filas pendientes: las
 * incompletas o sin intent deben resolverse a mano (no se inventan datos).
 */
public record ReprocessReport(
        int recorded,
        int alreadyRecorded,
        int ignoredRenotifications,
        int skippedIncomplete,
        int skippedWithoutIntent,
        int failed,
        List<String> failedTransactionIds) {
}
