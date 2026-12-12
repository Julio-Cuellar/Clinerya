package com.jclinical.payments.domain.tx;

import java.util.function.Supplier;

/**
 * Ejecuta un trabajo en una sola transacción local de Payments: si lanza, se revierte todo lo que
 * escribió. Si la llama una transacción mayor (p. ej. la del webhook, B8), participa de ella: en ese
 * caso no abre otra. El dominio no conoce Spring: la infraestructura lo implementa.
 */
public interface Atomic {

    /** Ejecuta {@code work} y devuelve su resultado; cualquier {@link RuntimeException} revierte. */
    <T> T run(Supplier<T> work);

    /** Sin transacción real: solo para pruebas que no necesitan reversión. */
    Atomic NONE = new Atomic() {
        @Override
        public <T> T run(Supplier<T> work) {
            return work.get();
        }
    };
}
