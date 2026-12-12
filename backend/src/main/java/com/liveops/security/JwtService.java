package com.liveops.security;

import com.liveops.config.AppProperties;
import com.liveops.domain.Role;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

@Service
public class JwtService {

    private final SecretKey signingKey;
    private final SecretKey previousSigningKey;
    private final long expirationMs;

    public JwtService(AppProperties properties) {
        byte[] keyBytes = properties.jwtSecret().getBytes(StandardCharsets.UTF_8);
        this.signingKey = Keys.hmacShaKeyFor(keyBytes);
        String prev = properties.previousJwtSecret();
        if (prev != null && !prev.isBlank() && prev.getBytes(StandardCharsets.UTF_8).length >= 32) {
            this.previousSigningKey = Keys.hmacShaKeyFor(prev.getBytes(StandardCharsets.UTF_8));
        } else {
            this.previousSigningKey = null;
        }
        this.expirationMs = properties.jwtExpirationMs();
    }

    public String generateToken(LiveOpsPrincipal principal) {
        return generateToken(principal, expirationMs);
    }

    public String generateToken(LiveOpsPrincipal principal, long customExpirationMs) {
        Date now = new Date();
        Date expiry = new Date(now.getTime() + customExpirationMs);
        return Jwts.builder()
                .subject(principal.userId().toString())
                .claim("tenantId", principal.tenantId().toString())
                .claim("email", principal.email())
                .claim("fullName", principal.fullName())
                .claim("role", principal.role().name())
                .issuedAt(now)
                .expiration(expiry)
                .signWith(signingKey)
                .compact();
    }

    public Instant computeExpiryInstant() {
        return Instant.now().plusMillis(expirationMs);
    }

    public LiveOpsPrincipal parseToken(String token) {
        Claims claims;
        try {
            claims = parseWithKey(token, signingKey);
        } catch (JwtException ex) {
            if (previousSigningKey == null) {
                throw ex;
            }
            claims = parseWithKey(token, previousSigningKey);
        }

        return new LiveOpsPrincipal(
                UUID.fromString(claims.getSubject()),
                UUID.fromString(claims.get("tenantId", String.class)),
                claims.get("email", String.class),
                claims.get("fullName", String.class),
                Role.valueOf(claims.get("role", String.class))
        );
    }

    private static Claims parseWithKey(String token, SecretKey key) {
        return Jwts.parser()
                .verifyWith(key)
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }
}
