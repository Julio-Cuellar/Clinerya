package com.jclinical.messaging.outbox;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Doble de prueba del outbox: conserva el orden de llegada y registra que paso con cada evento.
 */
class InMemoryOutboxStore implements OutboxStore {

    final List<OutboxEvent> pending = new ArrayList<>();
    final List<UUID> published = new ArrayList<>();
    final Map<UUID, String> failed = new LinkedHashMap<>();
    final Map<UUID, String> dead = new LinkedHashMap<>();
    final Map<UUID, Integer> attempts = new LinkedHashMap<>();

    @Override
    public void append(OutboxEvent event) {
        pending.add(event);
    }

    @Override
    public List<OutboxEvent> claimBatch(int limit) {
        return pending.stream()
                .filter(event -> !published.contains(event.id()) && !dead.containsKey(event.id()))
                .limit(limit)
                .map(event -> new OutboxEvent(event.id(), event.routingKey(), event.payloadType(), event.payload(),
                        event.createdAt(), attempts.getOrDefault(event.id(), 0)))
                .toList();
    }

    @Override
    public void markPublished(UUID eventId) {
        published.add(eventId);
    }

    @Override
    public void markFailed(UUID eventId, String error) {
        failed.put(eventId, error);
        attempts.merge(eventId, 1, Integer::sum);
    }

    @Override
    public void markDead(UUID eventId, String error) {
        dead.put(eventId, error);
    }
}
