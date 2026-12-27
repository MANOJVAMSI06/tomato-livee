package com.tomatolive.auth;

import com.tomatolive.config.AppProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;

@Service
public class JwtService {

    private final SecretKey secretKey;
    private final long expirationSeconds;

    public JwtService(AppProperties props) {
        String raw = props.jwt().secret();
        if (raw == null || raw.length() < 32) {
            raw = (raw == null ? "" : raw) + "0123456789abcdef0123456789abcdef";
        }
        this.secretKey = Keys.hmacShaKeyFor(raw.getBytes(StandardCharsets.UTF_8));
        this.expirationSeconds = props.jwt().expirationSeconds();
    }

    public String generateToken(User user, String actorId) {
        Instant now = Instant.now();
        Instant exp = now.plusSeconds(expirationSeconds);
        var builder = Jwts.builder()
                .subject(user.getId())
                .claim("email", user.getEmail())
                .claim("name", user.getFullName())
                .claim("role", user.getRole().name())
                .issuedAt(Date.from(now))
                .expiration(Date.from(exp));
        if (actorId != null && !actorId.isBlank()) {
            builder.claim("actorId", actorId);
        }
        return builder.signWith(secretKey).compact();
    }

    public UserPrincipal parseToken(String token) {
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(secretKey)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
            String userId = claims.getSubject();
            String email = claims.get("email", String.class);
            String name = claims.get("name", String.class);
            String roleStr = claims.get("role", String.class);
            String actorId = claims.get("actorId", String.class);
            if (userId == null || roleStr == null) {
                return null;
            }
            return new UserPrincipal(userId, email, name, Role.valueOf(roleStr), actorId);
        } catch (JwtException | IllegalArgumentException ex) {
            return null;
        }
    }
}
