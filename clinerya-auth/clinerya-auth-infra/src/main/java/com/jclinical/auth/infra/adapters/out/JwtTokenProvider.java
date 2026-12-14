package com.jclinical.auth.infra.adapters.out;

import com.jclinical.auth.domain.ports.out.TokenProviderPort;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Date;
import java.util.UUID;

@Component
public class JwtTokenProvider implements TokenProviderPort {

    /**
     * Todo token lleva su tipo declarado y la validación exige el tipo esperado. Sin esto,
     * firma y expiración son lo único que se comprueba y un refresh token (7 días) sirve
     * como bearer de acceso, o un access token sirve para renovar indefinidamente.
     */
    private static final String CLAIM_TYPE = "type";
    private static final String CLAIM_FAMILY = "fam";
    private static final String TYPE_ACCESS = "ACCESS";
    private static final String TYPE_REFRESH = "REFRESH";

    private final SecretKey key;
    private final long validityInMilliseconds;
    private final long refreshValidityInMilliseconds;
    private final Clock clock;

    /**
     * Construye el proveedor JWT y usa el reloj UTC del sistema.
     *
     * @param secret secreto de firma HS384
     * @param validityInMilliseconds vigencia de los tokens de acceso
     * @param refreshValidityInMilliseconds vigencia de los refresh tokens
     * @throws IllegalStateException si el secreto no tiene al menos 48 bytes
     */
    @Autowired
    public JwtTokenProvider(
            @Value("${jwt.secret}") String secret,
            @Value("${jwt.expiration:1800000}") long validityInMilliseconds,
            @Value("${jwt.refresh-expiration:604800000}") long refreshValidityInMilliseconds) {
        this(secret, validityInMilliseconds, refreshValidityInMilliseconds, Clock.systemUTC());
    }

    /**
     * Construye el proveedor JWT con un reloj inyectable.
     *
     * @param secret secreto de firma HS384
     * @param validityInMilliseconds vigencia de los tokens de acceso
     * @param refreshValidityInMilliseconds vigencia de los refresh tokens
     * @param clock reloj para emitir los claims temporales y calcular expiración
     * @throws IllegalStateException si el secreto no tiene al menos 48 bytes
     */
    public JwtTokenProvider(String secret, long validityInMilliseconds,
                            long refreshValidityInMilliseconds, Clock clock) {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < 48) {
            throw new IllegalStateException(
                    "jwt.secret no está configurado o es demasiado corto (mínimo 48 bytes para HS384). "
                            + "Define un secreto aleatorio robusto vía la propiedad jwt.secret antes de arrancar la aplicación.");
        }
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.validityInMilliseconds = validityInMilliseconds;
        this.refreshValidityInMilliseconds = refreshValidityInMilliseconds;
        this.clock = clock;
    }

    @Override
    public String createToken(UUID userId, String email) {
        return build(userId, email, TYPE_ACCESS, validityInMilliseconds, null);
    }

    /**
     * Emite un refresh token con una familia nueva y un {@code jti} aleatorio.
     *
     * @param userId identificador del usuario
     * @param email correo asociado al usuario
     * @return refresh token firmado
     */
    @Override
    public String createRefreshToken(UUID userId, String email) {
        return createRefreshToken(userId, email, UUID.randomUUID());
    }

    /**
     * Emite un refresh token con un {@code jti} nuevo dentro de la familia recibida.
     *
     * @param userId identificador del usuario
     * @param email correo asociado al usuario
     * @param familyId UUID de familia que se conserva
     * @return refresh token firmado
     * @throws IllegalArgumentException si {@code familyId} es nulo
     */
    @Override
    public String createRefreshToken(UUID userId, String email, UUID familyId) {
        if (familyId == null) {
            throw new IllegalArgumentException("La familia del refresh token es obligatoria");
        }
        return build(userId, email, TYPE_REFRESH, refreshValidityInMilliseconds, familyId);
    }

    private String build(UUID userId, String email, String type, long ttlMillis, UUID familyId) {
        Date now = Date.from(clock.instant());
        var builder = Jwts.builder()
                .subject(userId.toString())
                .claim("email", email)
                .claim(CLAIM_TYPE, type)
                .issuedAt(now)
                .expiration(new Date(now.getTime() + ttlMillis));
        if (TYPE_REFRESH.equals(type)) {
            builder.id(UUID.randomUUID().toString())
                    .claim(CLAIM_FAMILY, familyId.toString());
        }
        return builder.signWith(key).compact();
    }

    @Override
    public boolean validateAccessToken(String token) {
        return hasType(token, TYPE_ACCESS);
    }

    @Override
    public boolean validateRefreshToken(String token) {
        return hasType(token, TYPE_REFRESH);
    }

    private boolean hasType(String token, String expectedType) {
        try {
            return expectedType.equals(parseClaims(token).get(CLAIM_TYPE, String.class));
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    public String getUserIdFromToken(String token) {
        return parseClaims(token).getSubject();
    }

    @Override
    public String getEmailFromToken(String token) {
        return parseClaims(token).get("email", String.class);
    }

    @Override
    public long millisUntilExpiry(String token) {
        try {
            Date expiration = parseClaims(token).getExpiration();
            if (expiration == null) {
                return 0L;
            }
            return Math.max(0L, expiration.getTime() - clock.millis());
        } catch (Exception e) {
            return 0L;
        }
    }

    /**
     * Lee la familia del refresh token; los tokens legados no contienen este claim.
     *
     * @param token JWT firmado
     * @return UUID de familia, o {@code null} si el claim no existe
     * @throws io.jsonwebtoken.JwtException si el token no es válido o expiró
     * @throws IllegalArgumentException si el claim no representa un UUID
     */
    @Override
    public UUID getRefreshFamilyId(String token) {
        String family = parseClaims(token).get(CLAIM_FAMILY, String.class);
        return family == null ? null : UUID.fromString(family);
    }

    /**
     * Lee el identificador de token; los tokens legados no contienen este claim.
     *
     * @param token JWT firmado
     * @return UUID de token, o {@code null} si el claim no existe
     * @throws io.jsonwebtoken.JwtException si el token no es válido o expiró
     * @throws IllegalArgumentException si el claim no representa un UUID
     */
    @Override
    public UUID getTokenIdFromToken(String token) {
        String tokenId = parseClaims(token).getId();
        return tokenId == null ? null : UUID.fromString(tokenId);
    }

    /**
     * Devuelve la vida configurada de un refresh token nuevo.
     *
     * @return vigencia completa en milisegundos
     */
    @Override
    public long refreshTokenLifetimeMillis() {
        return refreshValidityInMilliseconds;
    }

    private Claims parseClaims(String token) {
        return Jwts.parser()
                .verifyWith(key)
                .clock(() -> Date.from(clock.instant()))
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }
}
