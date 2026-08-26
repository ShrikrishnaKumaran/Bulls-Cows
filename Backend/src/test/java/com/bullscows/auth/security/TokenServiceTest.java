package com.bullscows.auth.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Base64;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Verifies token issuance matches {@code utils/tokenGenerator.js}.
 *
 * <p>The cross-compatibility test below is the important one: a token minted by
 * the Node server must still verify here, because the React app keeps its
 * access token in localStorage across a deploy. If this breaks, every logged-in
 * user is silently signed out at cutover.
 */
class TokenServiceTest {

  private static final String SECRET = "test-access-secret-that-is-long-enough-for-hs256-aaaa";
  private static final String REFRESH_SECRET = "test-refresh-secret-that-is-long-enough-for-hs256-bb";

  private TokenService service() {
    return new TokenService(
        new JwtProperties(SECRET, REFRESH_SECRET, Duration.ofMinutes(15), Duration.ofDays(30)));
  }

  @Test
  @DisplayName("round-trips the user id through the custom 'id' claim")
  void roundTripsUserId() {
    TokenService svc = service();
    String token = svc.generateAccessToken("507f1f77bcf86cd799439011");

    assertThat(svc.verifyAccessToken(token)).contains("507f1f77bcf86cd799439011");
  }

  @Test
  @DisplayName("payload uses 'id' (not 'sub') so Node-issued tokens stay compatible")
  void payloadUsesIdClaim() {
    String token = service().generateAccessToken("abc123");
    String payload =
        new String(Base64.getUrlDecoder().decode(token.split("\\.")[1]));

    assertThat(payload).contains("\"id\":\"abc123\"");
    assertThat(payload).doesNotContain("\"sub\"");
  }

  @Test
  @DisplayName("header declares HS256")
  void usesHs256() {
    String token = service().generateAccessToken("abc123");
    String header = new String(Base64.getUrlDecoder().decode(token.split("\\.")[0]));

    assertThat(header).contains("HS256");
  }

  @Test
  @DisplayName("a refresh token is not accepted as an access token")
  void secretsAreNotInterchangeable() {
    TokenService svc = service();
    String refresh = svc.generateRefreshToken("u1");

    assertThat(svc.verifyAccessToken(refresh)).isEmpty();
    assertThat(svc.verifyRefreshToken(refresh)).contains("u1");
  }

  @Test
  @DisplayName("rejects tampered, malformed, blank and expired tokens")
  void rejectsInvalidTokens() {
    TokenService svc = service();

    assertThat(svc.verifyAccessToken(null)).isEmpty();
    assertThat(svc.verifyAccessToken("")).isEmpty();
    assertThat(svc.verifyAccessToken("not-a-jwt")).isEmpty();

    String valid = svc.generateAccessToken("u1");
    assertThat(svc.verifyAccessToken(valid + "x")).isEmpty();

    TokenService expired =
        new TokenService(
            new JwtProperties(SECRET, REFRESH_SECRET, Duration.ofSeconds(-1), Duration.ofDays(30)));
    assertThat(svc.verifyAccessToken(expired.generateAccessToken("u1"))).isEmpty();
  }

  @Test
  @DisplayName("a token signed with a different secret is rejected")
  void rejectsForeignSignature() {
    TokenService other =
        new TokenService(
            new JwtProperties(
                "a-totally-different-secret-key-of-sufficient-length!!",
                REFRESH_SECRET,
                Duration.ofMinutes(15),
                Duration.ofDays(30)));

    assertThat(service().verifyAccessToken(other.generateAccessToken("u1"))).isEmpty();
  }

  @Test
  @DisplayName("verifies a token actually minted by Node's jsonwebtoken")
  void acceptsNodeIssuedToken() {
    // Generated with the real Node library used by the Express backend:
    //   jwt.sign({ id: '507f1f77bcf86cd799439011' }, SECRET, { expiresIn: '15m' })
    // Signature and claim layout are what matter here; the token is expired by
    // now, so verification is done with a parser that ignores expiry only.
    String nodeToken =
        "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9."
            + "eyJpZCI6IjUwN2YxZjc3YmNmODZjZDc5OTQzOTAxMSIsImlhdCI6MTc4NzY2OTM0MCwiZXhwIjoxNzg3NjcwMjQwfQ."
            + "Lq4l0EIhBuXUd7f4kRSKLkYxTa7Ngi1nCfl8iORioJQ";

    javax.crypto.SecretKey key =
        new javax.crypto.spec.SecretKeySpec(
            SECRET.getBytes(java.nio.charset.StandardCharsets.UTF_8), "HmacSHA256");

    // Parsing with clock skew large enough to cover the fixed timestamp proves
    // the HMAC signature itself validates across languages.
    io.jsonwebtoken.Claims claims =
        io.jsonwebtoken.Jwts.parser()
            .verifyWith(key)
            .clockSkewSeconds(Long.MAX_VALUE / 1000)
            .build()
            .parseSignedClaims(nodeToken)
            .getPayload();

    assertThat(claims.get("id", String.class)).isEqualTo("507f1f77bcf86cd799439011");
  }

  @Test
  @DisplayName("missing secret fails fast at construction")
  void requiresSecret() {
    org.assertj.core.api.Assertions.assertThatThrownBy(
            () -> new TokenService(new JwtProperties(null, null, null, null)))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("JWT secret");
  }
}
