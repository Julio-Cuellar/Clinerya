package com.jclinical.messaging.outbox;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.time.LocalDateTime;

/**
 * Doble de prueba del outbox: conserva el orden de llegada y registra que paso con cada evento.
 */
class InMemoryOutboxStore implements OutboxStore {

    final List<OutboxEvent> pending = new ArrayList<>();
    final List<UUID> published = new ArrayList<>();
    final Map<UUID, String> failed = new LinkedHashMap<>();
    final Map<UUID, String> dead = new LinkedHashMap<>();
    final Map<UUID, Integer> attempts = new LinkedHashMap<>();
    final Map<UUID, LocalDateTime> retryAt = new LinkedHashMap<>();
    LocalDateTime now = LocalDateTime.now();

    @Override
    public void append(OutboxEvent event) {
        pending.add(event);
    }

    @Override
    public List<OutboxEvent> claimBatch(int limit) {
        return pending.stream()
                .filter(event -> !published.contains(event.id()) && !dead.containsKey(event.id()))
                .filter(event -> retryAt.get(event.id()) == null || !retryAt.get(event.id()).isAfter(now))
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
    public void markFailed(UUID eventId, String error, LocalDateTime notBefore) {
        markFailed(eventId, error);
        retryAt.put(eventId, notBefore);
    }

    @Override
    public void markDead(UUID eventId, String error) {
        dead.put(eventId, error);
    }

    @Override
    public boolean replayDead(UUID eventId, LocalDateTime notBefore) {
        if (dead.remove(eventId) == null) {
            return false;
        }
        attempts.put(eventId, 0);
        retryAt.put(eventId, notBefore);
        return true;
    }

    @Override
    public int replayDeadBatch(int limit, LocalDateTime notBefore) {
        int restored = 0;
        for (UUID id : List.copyOf(dead.keySet())) {
            if (restored >= limit) {
                break;
            }
            if (replayDead(id, notBefore)) {
                restored++;
            }
        }
        return restored;
    }
}
