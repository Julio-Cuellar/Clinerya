package com.jclinical.billing.domain.ports.out;

import java.util.function.Supplier;

/** Ejecuta un trabajo completo en una sola transacción de base de datos. */
public interface TransactionRunnerPort {

    <T> T inTransaction(Supplier<T> work);
}
