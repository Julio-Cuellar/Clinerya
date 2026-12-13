package com.jclinical.payments.domain.settings;

import com.jclinical.payments.domain.account.ClinicPeyAccount;
import com.jclinical.payments.domain.account.ClinicPeyAccountPort;
import com.jclinical.payments.domain.account.ClinicPeyCredentialsPort;
import com.jclinical.payments.domain.account.DuplicatePeyApiKeyException;
import com.jclinical.payments.domain.account.PeyCredentials;
import com.jclinical.payments.domain.pey.PeyClient;
import com.jclinical.payments.domain.pey.PeyClientProvider;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

final class InMemoryPeySettings implements ClinicPeyCredentialsPort, PeyClientProvider, PeySettingsAuditPort {

    final Map<UUID, PeyCredentials> credentials = new LinkedHashMap<>();
    final Map<UUID, ClinicPeyAccount> accounts = new LinkedHashMap<>();
    final List<UUID> invalidations = new ArrayList<>();
    final List<AuditEntry> audit = new ArrayList<>();

    final ClinicPeyAccountPort accountPort = new ClinicPeyAccountPort() {
        @Override
        public Optional<ClinicPeyAccount> findByClinic(UUID clinicId) {
            return Optional.ofNullable(accounts.get(clinicId));
        }

        @Override
        public void save(ClinicPeyAccount account) {
            accounts.put(account.clinicId(), account);
        }
    };

    @Override
    public Optional<PeyCredentials> findByClinic(UUID clinicId) {
        return Optional.ofNullable(credentials.get(clinicId));
    }

    @Override
    public Optional<PeyCredentials> findByWebhookKey(String webhookKey) {
        return credentials.values().stream().filter(c -> c.webhookKey().equals(webhookKey)).findFirst();
    }

    @Override
    public void save(PeyCredentials updated, UUID updatedBy) {
        if (updated.hasApiKey() && credentials.values().stream()
                .anyMatch(c -> !c.clinicId().equals(updated.clinicId()) && updated.apiKey().equals(c.apiKey()))) {
            throw new DuplicatePeyApiKeyException();
        }
        credentials.put(updated.clinicId(), updated);
    }

    @Override
    public void markConnectionVerified(UUID clinicId, Instant at) {
        credentials.computeIfPresent(clinicId, (id, c) ->
                new PeyCredentials(id, c.apiKey(), c.webhookSecret(), c.webhookKey(), at, c.webhookVerifiedAt()));
    }

    @Override
    public void markWebhookVerified(UUID clinicId, Instant at) {
        credentials.computeIfPresent(clinicId, (id, c) ->
                new PeyCredentials(id, c.apiKey(), c.webhookSecret(), c.webhookKey(), c.connectionVerifiedAt(), at));
    }

    @Override
    public PeyClient forClinic(UUID clinicId) {
        throw new AssertionError("Settings solo debe invalidar el proveedor");
    }

    @Override
    public void invalidate(UUID clinicId) {
        invalidations.add(clinicId);
    }

    @Override
    public void record(UUID clinicId, UUID userId, Action action, Instant at) {
        audit.add(new AuditEntry(clinicId, userId, action, at));
    }

    record AuditEntry(UUID clinicId, UUID userId, Action action, Instant at) {}
}
