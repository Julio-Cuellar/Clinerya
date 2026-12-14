package com.jclinical.payments.infra.settings;

import com.jclinical.payments.domain.secret.PeyApiKey;
import com.jclinical.payments.domain.settings.PeyConnectionCheckPort;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.net.http.HttpClient;
import java.time.Duration;

/** Comprueba una API key mediante una consulta de solo lectura. Ignora el cuerpo devuelto por Pey. */
public class PeyConnectionChecker implements PeyConnectionCheckPort {

    /** ULID reservado para la prueba. Su timestamp cero precede a las transacciones de Pey. */
    private static final String PROBE_TRANSACTION_ID = "00000000000000000000000000";
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(1);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(2);

    private final RestClient client;

    /** Recibe la URL base de Pey. La prueba usa tiempos límite cortos y nunca sigue redirecciones. */
    public PeyConnectionChecker(String baseUrl) {
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .connectTimeout(CONNECT_TIMEOUT)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build());
        factory.setReadTimeout(READ_TIMEOUT);
        this.client = RestClient.builder().baseUrl(baseUrl.replaceFirst("/+$", ""))
                .requestFactory(factory).build();
    }

    @Override
    public Status check(PeyApiKey apiKey) {
        try {
            return client.get().uri("/transaction/{id}", PROBE_TRANSACTION_ID)
                    .headers(headers -> headers.setBearerAuth(apiKey.reveal()))
                    .exchange((request, response) -> switch (response.getStatusCode().value()) {
                        case 200, 404 -> Status.OK;
                        case 401, 403 -> Status.INVALID_KEY;
                        default -> Status.UNREACHABLE;
                    });
        } catch (RestClientException | IllegalArgumentException failure) {
            return Status.UNREACHABLE;
        }
    }
}
