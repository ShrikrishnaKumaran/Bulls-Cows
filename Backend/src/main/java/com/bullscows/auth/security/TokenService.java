package com.bullscows.auth.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;
import javax.crypto.SecretKey;
import org.springframework.stereotype.Service;

/**
 * Issues and verifies the JWTs, reproducing {@code utils/tokenGenerator.js}.
 *
 * <p>Wire compatibility is deliberate and load-bearing: users are holding
 * tokens minted by the Node server right now, and the React app keeps its
 * access token in {@code localStorage} across a deploy. So this must match the
 * original exactly:
 *
 * <ul>
 *   <li>Algorithm <b>HS256</b>, key = the raw UTF-8 bytes of the secret.
 *   <li>The subject is carried in a custom <b>{@code id}</b> claim (not the
 *       standard {@code sub}) — {@code jwt.sign({ id }, ...)}.
 *   <li>Access and refresh tokens are signed with <b>different secrets</b>, so a
 *       refresh token can never be presented as an access token.
 * </ul>
 *
 * <p>Note {@code jjwt} normally requires ≥256-bit keys for HS256. The Node
 * secrets are shorter, so keys are built with {@code hmacShaKeyFor}-equivalent
 * raw bytes via {@link Jwts.SIG#HS256} and an explicit
 * {@link javax.crypto.spec.SecretKeySpec} to preserve compatibility rather than
 * silently changing the signature.
 */
@Service
public class TokenService {

  /** Claim holding the user id, matching the Node payload {@code { id }}. */
  public static final String CLAIM_ID = "id";

  private final SecretKey accessKey;
  private final SecretKey refreshKey;
  private final Duration accessExpiry;
  private final Duration refreshExpiry;

  public TokenService(JwtProperties properties) {
    this.accessKey = keyFrom(properties.secret());
    // tokenGenerator.js falls back to JWT_SECRET when JWT_REFRESH_SECRET is unset.
    String refresh =
        (properties.refreshSecret() == null || properties.refreshSecret().isBlank())
            ? properties.secret()
            : properties.refreshSecret();
    this.refreshKey = keyFrom(refresh);
    this.accessExpiry = properties.accessExpiry();
    this.refreshExpiry = properties.refreshExpiry();
  }

  private static SecretKey keyFrom(String secret) {
    if (secret == null || secret.isBlank()) {
      throw new IllegalStateException(
          "JWT secret is not configured; set JWT_SECRET (and JWT_REFRESH_SECRET)");
    }
    // Raw UTF-8 bytes, exactly what Node's jsonwebtoken uses for an HMAC string key.
    return new javax.crypto.spec.SecretKeySpec(
        secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
  }

  public String generateAccessToken(String userId) {
    return build(userId, accessKey, accessExpiry);
  }

  public String generateRefreshToken(String userId) {
    return build(userId, refreshKey, refreshExpiry);
  }

  private String build(String userId, SecretKey key, Duration ttl) {
    Instant now = Instant.now();
    return Jwts.builder()
        .claim(CLAIM_ID, userId)
        .issuedAt(Date.from(now))
        .expiration(Date.from(now.plus(ttl)))
        .signWith(key, Jwts.SIG.HS256)
        .compact();
  }

  /** @return the {@code id} claim if the access token is valid, else empty. */
  public Optional<String> verifyAccessToken(String token) {
    return verify(token, accessKey);
  }

  /** @return the {@code id} claim if the refresh token is valid, else empty. */
  public Optional<String> verifyRefreshToken(String token) {
    return verify(token, refreshKey);
  }

  private Optional<String> verify(String token, SecretKey key) {
    if (token == null || token.isBlank()) {
      return Optional.empty();
    }
    try {
      Claims claims = Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
      // Expiry is enforced by the parser; a malformed/absent id is treated as invalid.
      String id = claims.get(CLAIM_ID, String.class);
      return (id == null || id.isBlank()) ? Optional.empty() : Optional.of(id);
    } catch (JwtException | IllegalArgumentException e) {
      // Deliberately no logging of the token itself — authMiddleware.js printed
      // the raw failed JWT, which leaked credentials into logs.
      return Optional.empty();
    }
  }

  public Duration refreshExpiry() {
    return refreshExpiry;
  }
}
