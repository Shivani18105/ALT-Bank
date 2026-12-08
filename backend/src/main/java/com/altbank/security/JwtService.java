package com.altbank.security;

import com.altbank.config.AltBankProperties;
import com.altbank.domain.Role;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;

/** Issues and verifies short-lived HS256 access tokens. The secret comes from the environment only. */
@Component
public class JwtService {

    private final SecretKey key;
    private final String issuer;
    private final long ttlMinutes;

    public JwtService(AltBankProperties props) {
        byte[] secret = props.jwt().secret() == null ? new byte[0] : props.jwt().secret().getBytes(StandardCharsets.UTF_8);
        if (secret.length < 32) {
            throw new IllegalStateException("ALT_JWT_SECRET must be at least 32 bytes long");
        }
        this.key = Keys.hmacShaKeyFor(secret);
        this.issuer = props.jwt().issuer();
        this.ttlMinutes = props.jwt().ttlMinutes();
    }

    public String issue(AuthenticatedUser user) {
        Instant now = Instant.now();
        var builder = Jwts.builder()
                .issuer(issuer)
                .subject(user.username())
                .claim("uid", user.userId())
                .claim("role", user.role().name())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(ttlMinutes * 60)));
        if (user.customerId() != null) {
            builder.claim("cid", user.customerId());
        }
        return builder.signWith(key).compact();
    }

    public long ttlSeconds() {
        return ttlMinutes * 60;
    }

    /** Empty if the token is malformed, expired, wrongly signed or from another issuer. */
    public Optional<AuthenticatedUser> parse(String token) {
        try {
            Claims claims = Jwts.parser().verifyWith(key).requireIssuer(issuer).build()
                    .parseSignedClaims(token).getPayload();
            Object cid = claims.get("cid");
            return Optional.of(new AuthenticatedUser(
                    ((Number) claims.get("uid")).longValue(),
                    claims.getSubject(),
                    Role.valueOf(claims.get("role", String.class)),
                    cid == null ? null : ((Number) cid).longValue()));
        } catch (JwtException | IllegalArgumentException | ClassCastException | NullPointerException e) {
            return Optional.empty();
        }
    }
}
