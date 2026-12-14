package com.jclinical.payments.infra.pey;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jclinical.payments.domain.account.ClinicPeyCredentialsPort;
import com.jclinical.payments.domain.account.PeyAccountNotConfiguredException;
import com.jclinical.payments.domain.account.PeyCredentials;
import com.jclinical.payments.domain.pey.PeyClient;
import com.jclinical.payments.domain.pey.PeyClientProvider;
import com.jclinical.payments.domain.pey.PeyCallEvidencePort;
import com.jclinical.payments.domain.secret.PeyApiKey;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/** Reutiliza un cliente por clínica mientras coincida con la API key guardada. Resolverlo no llama a Pey. */
public final class ClinicPeyClientProvider implements PeyClientProvider {

    private final ClinicPeyCredentialsPort credentials;
    private final URI baseUri;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final Duration connectTimeout;
    private final Duration readTimeout;
    private final Duration totalTimeout;
    private final PeyCallEvidencePort evidence;
    private final ConcurrentMap<UUID, CachedClient> clients = new ConcurrentHashMap<>();

    /**
     * Configura la URL y los timeouts compartidos de conexión, lectura y operación completa.
     * El reloj se usa para calcular la caducidad de los cobros como instante UTC.
     */
    public ClinicPeyClientProvider(ClinicPeyCredentialsPort credentials, URI baseUri, ObjectMapper mapper, Clock clock,
                                   Duration connectTimeout, Duration readTimeout, Duration totalTimeout) {
        this(credentials, baseUri, mapper, clock, connectTimeout, readTimeout, totalTimeout, PeyCallEvidencePort.NOOP);
    }

    /** Configura clientes con clínica y escritura durable de evidencia por llamada. */
    public ClinicPeyClientProvider(ClinicPeyCredentialsPort credentials, URI baseUri, ObjectMapper mapper, Clock clock,
                                   Duration connectTimeout, Duration readTimeout, Duration totalTimeout,
                                   PeyCallEvidencePort evidence) {
        this.credentials = credentials;
        this.baseUri = HttpPeyClient.validateBaseUri(baseUri);
        this.mapper = mapper;
        this.clock = clock;
        this.connectTimeout = HttpPeyClient.positive(connectTimeout, "connectTimeout");
        this.readTimeout = HttpPeyClient.positive(readTimeout, "readTimeout");
        this.totalTimeout = HttpPeyClient.positive(totalTimeout, "totalTimeout");
        this.evidence = evidence;
    }

    /**
     * Relee la API key y actualiza la caché de la clínica en una sola operación por clínica.
     *
     * @throws PeyAccountNotConfiguredException si la clínica no tiene API key guardada
     */
    @Override
    public PeyClient forClinic(UUID clinicId) {
        CachedClient selected = clients.compute(clinicId, (id, cached) -> {
            PeyApiKey key = credentials.findByClinic(id).map(PeyCredentials::apiKey).orElse(null);
            if (key == null) {
                return null;
            }
            if (cached != null && key.equals(cached.key())) {
                return cached;
            }
            return new CachedClient(key,
                    new HttpPeyClient(id, baseUri, key, mapper, clock, connectTimeout, readTimeout, totalTimeout, evidence));
        });
        if (selected == null) {
            throw new PeyAccountNotConfiguredException(clinicId);
        }
        return selected.client();
    }

    /** Retira el cliente de la caché; repetir la invalidación no tiene efectos adicionales. */
    @Override
    public void invalidate(UUID clinicId) {
        clients.remove(clinicId);
    }

    private record CachedClient(PeyApiKey key, PeyClient client) { }
}
