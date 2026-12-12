package com.jclinical.auth.infra.adapters.out;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Familia de refresh tokens revocada hasta que vencen sus credenciales.
 */
@Entity
@Table(name = "revoked_refresh_families", schema = "core")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class RevokedRefreshFamilyEntity {

    /** Identificador único de la familia revocada. */
    @Id
    @Column(name = "family_id", nullable = false)
    private UUID familyId;

    /** Vencimiento después del cual se puede purgar la revocación. */
    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    /** Instante local almacenado al revocar la familia. */
    @Column(name = "revoked_at", nullable = false)
    private LocalDateTime revokedAt;
}
