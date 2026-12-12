package com.jclinical.auth.infra.adapters.out;

import com.jclinical.auth.domain.ports.out.TokenRepositoryPort;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HexFormat;
import java.util.UUID;

/**
 * Blacklist de tokens respaldada en base de datos.
 *
 * <p>Sustituye a la implementación en memoria: aquella perdía todos los logouts en cada
 * reinicio y no se compartiría entre instancias, de modo que un token robado seguía
 * siendo válido hasta expirar por su cuenta.
 *
 * <p>Se persiste el SHA-256 del token, no el token: la tabla no debe entregar
 * credenciales utilizables a quien logre leerla.
 */
@Repository
@Slf4j
public class SqlTokenRepository implements TokenRepositoryPort {

    private final SpringDataRevokedTokenRepository repository;
    private final SpringDataRevokedRefreshFamilyRepository familyRepository;

    /**
     * Crea el repositorio SQL con los adaptadores de tokens y familias.
     *
     * @param repository acceso a tokens usados o revocados
     * @param familyRepository acceso a familias revocadas
     */
    public SqlTokenRepository(SpringDataRevokedTokenRepository repository,
                              SpringDataRevokedRefreshFamilyRepository familyRepository) {
        this.repository = repository;
        this.familyRepository = familyRepository;
    }

    @Override
    @Transactional
    public void blacklistToken(String token, long expirationTimeMs) {
        if (token == null || token.isBlank() || expirationTimeMs <= 0) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        RevokedTokenEntity entity = new RevokedTokenEntity(
                hash(token),
                LocalDateTime.ofInstant(Instant.now().plusMillis(expirationTimeMs), ZoneId.systemDefault()),
                now);
        repository.save(entity);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isBlacklisted(String token) {
        if (token == null || token.isBlank()) {
            return false;
        }
        return repository.existsByTokenHashAndExpiresAtAfter(hash(token), LocalDateTime.now());
    }

    @Override
    @Transactional
    public boolean markUsed(String token, long expirationTimeMs) {
        if (token == null || token.isBlank() || expirationTimeMs <= 0) {
            return false;
        }
        Instant now = Instant.now();
        ZoneId zone = ZoneId.systemDefault();
        int inserted = repository.insertIfAbsent(
                hash(token),
                LocalDateTime.ofInstant(now.plusMillis(expirationTimeMs), zone),
                LocalDateTime.ofInstant(now, zone));
        return inserted == 1;
    }

    @Override
    @Transactional(readOnly = true)
    public Instant usedAt(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        LocalDateTime revokedAt = repository.findRevokedAtByTokenHash(hash(token));
        return revokedAt == null ? null : revokedAt.atZone(ZoneId.systemDefault()).toInstant();
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isRefreshFamilyRevoked(UUID familyId) {
        return familyId != null
                && familyRepository.existsByFamilyIdAndExpiresAtAfter(familyId, LocalDateTime.now());
    }

    @Override
    @Transactional
    public void revokeRefreshFamily(UUID familyId, long expirationTimeMs) {
        if (familyId == null || expirationTimeMs <= 0) {
            return;
        }
        Instant now = Instant.now();
        ZoneId zone = ZoneId.systemDefault();
        familyRepository.insertIfAbsent(
                familyId,
                LocalDateTime.ofInstant(now.plusMillis(expirationTimeMs), zone),
                LocalDateTime.ofInstant(now, zone));
    }

    /**
     * Las entradas expiradas ya no aportan nada: el token es rechazado por su propia
     * expiración. Se barren para que la tabla no crezca sin límite.
     */
    @Scheduled(fixedRate = 60 * 60 * 1000L)
    @Transactional
    public void purgeExpired() {
        LocalDateTime now = LocalDateTime.now();
        int removedTokens = repository.deleteExpired(now);
        int removedFamilies = familyRepository.deleteExpired(now);
        if (removedTokens > 0 || removedFamilies > 0) {
            log.debug("Barrido de revocaciones: {} tokens y {} familias expirados eliminados",
                    removedTokens, removedFamilies);
        }
    }

    private String hash(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 no está disponible.", exception);
        }
    }
}
