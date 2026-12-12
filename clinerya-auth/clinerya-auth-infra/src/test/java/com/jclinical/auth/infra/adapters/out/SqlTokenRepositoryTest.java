package com.jclinical.auth.infra.adapters.out;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.jpa.repository.Query;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SqlTokenRepositoryTest {

    @Mock private SpringDataRevokedTokenRepository revokedTokens;
    @Mock private SpringDataRevokedRefreshFamilyRepository revokedFamilies;

    @Test
    void markUsedReturnsWhetherTheAtomicInsertWonAndStoresOnlyTheHash() {
        when(revokedTokens.insertIfAbsent(any(), any(), any())).thenReturn(1, 0);
        SqlTokenRepository repository = new SqlTokenRepository(revokedTokens, revokedFamilies);

        assertTrue(repository.markUsed("refresh-token", 60_000L));
        assertFalse(repository.markUsed("refresh-token", 60_000L));

        ArgumentCaptor<String> hash = ArgumentCaptor.forClass(String.class);
        verify(revokedTokens, org.mockito.Mockito.times(2)).insertIfAbsent(hash.capture(), any(), any());
        assertNotEquals("refresh-token", hash.getValue());
        assertTrue(hash.getValue().matches("[0-9a-f]{64}"));
    }

    @Test
    void familyRevocationIsInsertedIdempotentlyAndCanBeChecked() {
        UUID familyId = UUID.fromString("4b9d22c0-8663-4d11-9f24-4dccfa471a6a");
        when(revokedFamilies.existsByFamilyIdAndExpiresAtAfter(any(), any())).thenReturn(true);
        SqlTokenRepository repository = new SqlTokenRepository(revokedTokens, revokedFamilies);

        repository.revokeRefreshFamily(familyId, 604_800_000L);

        assertTrue(repository.isRefreshFamilyRevoked(familyId));
        verify(revokedFamilies).insertIfAbsent(any(UUID.class), any(LocalDateTime.class), any(LocalDateTime.class));
    }

    @Test
    void hourlyPurgeRemovesExpiredTokensAndFamilies() {
        SqlTokenRepository repository = new SqlTokenRepository(revokedTokens, revokedFamilies);

        repository.purgeExpired();

        verify(revokedTokens).deleteExpired(any(LocalDateTime.class));
        verify(revokedFamilies).deleteExpired(any(LocalDateTime.class));
    }

    @Test
    void atomicInsertQueriesIgnoreConcurrentDuplicates() throws Exception {
        String tokenQuery = SpringDataRevokedTokenRepository.class
                .getMethod("insertIfAbsent", String.class, LocalDateTime.class, LocalDateTime.class)
                .getAnnotation(Query.class).value();
        String familyQuery = SpringDataRevokedRefreshFamilyRepository.class
                .getMethod("insertIfAbsent", UUID.class, LocalDateTime.class, LocalDateTime.class)
                .getAnnotation(Query.class).value();

        assertTrue(tokenQuery.contains("ON CONFLICT (token_hash) DO NOTHING"));
        assertTrue(familyQuery.contains("ON CONFLICT (family_id) DO NOTHING"));
    }
}
