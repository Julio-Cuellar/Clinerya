/**
 * Adaptadores del módulo de pagos: cliente de Pey (push y QR), webhook público, persistencia en el
 * esquema {@code payments}, bandeja de salida y configuración de RabbitMQ.
 *
 * <p>Esta capa es la única que lee la llave de Pey de la base (cifrada) y la entrega al cliente
 * HTTP. Ningún otro módulo depende de ella.
 */
package com.jclinical.payments.infra;
