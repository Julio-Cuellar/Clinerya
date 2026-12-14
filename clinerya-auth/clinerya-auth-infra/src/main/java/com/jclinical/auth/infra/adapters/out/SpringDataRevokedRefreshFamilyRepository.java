package com.jclinical.auth.infra.adapters.out;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Acceso JPA a las familias de refresh revocadas.
 */
public interface SpringDataRevokedRefreshFamilyRepository
        extends JpaRepository<RevokedRefreshFamilyEntity, UUID> {

    /**
     * Comprueba que la familia siga revocada y su vencimiento sea futuro.
     *
     * @param familyId familia consultada
     * @param now instante de comparación
     * @return {@code true} si la revocación sigue vigente
     */
    boolean existsByFamilyIdAndExpiresAtAfter(UUID familyId, LocalDateTime now);

    /**
     * Registra la revocación sin fallar si otro proceso ya la insertó.
     *
     * @param familyId identificador de familia
     * @param expiresAt vencimiento de la familia
     * @param revokedAt timestamp de revocación
     * @return 1 si se insertó; 0 si ya existía
     */
    @Modifying
    @Transactional
    @Query(value = "INSERT INTO core.revoked_refresh_families (family_id, expires_at, revoked_at) "
            + "VALUES (:familyId, :expiresAt, :revokedAt) "
            + "ON CONFLICT (family_id) DO NOTHING", nativeQuery = true)
    int insertIfAbsent(@Param("familyId") UUID familyId,
                       @Param("expiresAt") LocalDateTime expiresAt,
                       @Param("revokedAt") LocalDateTime revokedAt);

    /**
     * Elimina las familias cuya revocación ya venció.
     *
     * @param now instante de corte
     * @return cantidad de filas eliminadas
     */
    @Modifying
    @Query("delete from RevokedRefreshFamilyEntity f where f.expiresAt < :now")
    int deleteExpired(@Param("now") LocalDateTime now);
}
