/**
 * Dominio de cobros CoDi con Pey (CLINYA-2 / CLINYA-3).
 *
 * <p>Reglas del módulo:
 * <ul>
 *   <li>El dominio no conoce Spring ni a otros módulos: solo {@code clinerya-core}.</li>
 *   <li>Los montos viajan como enteros en centavos ({@code long}), nunca como decimales.</li>
 *   <li>La llave de Pey de cada clínica ({@link com.jclinical.payments.domain.secret.PeyApiKey}) vive
 *       solo en este módulo. La automatización (chatbot) pide cobros por los puertos de entrada y
 *       recibe eventos; nunca ve la llave. Lo vigila {@code PaymentsIsolationArchTest}.</li>
 *   <li>Sin llaves foráneas hacia tablas de otros módulos (regla 1.6): {@code clinic_id},
 *       {@code request_id} y similares son identificadores de correlación.</li>
 * </ul>
 */
package com.jclinical.payments.domain;
