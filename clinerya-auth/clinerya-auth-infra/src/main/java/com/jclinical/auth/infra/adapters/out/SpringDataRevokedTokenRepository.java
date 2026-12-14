package com.jclinical.auth.infra.adapters.out;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

public interface SpringDataRevokedTokenRepository extends JpaRepository<RevokedTokenEntity, String> {

    /**
     * Comprueba que el hash exista y su vencimiento siga vigente.
     *
     * @param tokenHash hash SHA-256 del token
     * @param now instante de comparación
     * @return {@code true} si el token sigue revocado
     */
    boolean existsByTokenHashAndExpiresAtAfter(String tokenHash, LocalDateTime now);

    /**
     * Inserta el primer uso del token, sin reemplazar el registro de una carrera concurrente.
     *
     * @param tokenHash hash SHA-256 del token
     * @param expiresAt vencimiento del registro
     * @param revokedAt timestamp en que se consumió el token
     * @return 1 si se insertó; 0 si ya había un registro
     */
    @Modifying
    @Transactional
    @Query(value = "INSERT INTO core.revoked_tokens (token_hash, expires_at, revoked_at) "
            + "VALUES (:tokenHash, :expiresAt, :revokedAt) "
            + "ON CONFLICT (token_hash) DO NOTHING", nativeQuery = true)
    int insertIfAbsent(@Param("tokenHash") String tokenHash,
                       @Param("expiresAt") LocalDateTime expiresAt,
                       @Param("revokedAt") LocalDateTime revokedAt);

    /**
     * Recupera la hora en que se consumió o revocó un token.
     *
     * @param tokenHash hash SHA-256 del token
     * @return timestamp almacenado o {@code null} si no existe
     */
    @Query("select t.revokedAt from RevokedTokenEntity t where t.tokenHash = :tokenHash")
    LocalDateTime findRevokedAtByTokenHash(@Param("tokenHash") String tokenHash);

    /**
     * Elimina los registros de tokens vencidos.
     *
     * @param now instante de corte
     * @return cantidad de filas eliminadas
     */
    @Modifying
    @Query("delete from RevokedTokenEntity t where t.expiresAt < :now")
    int deleteExpired(@Param("now") LocalDateTime now);
}
