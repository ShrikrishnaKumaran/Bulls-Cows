package com.bullscows.auth.security;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * JWT settings bound from {@code app.jwt.*}.
 *
 * <p>Expiry values are written in the Node {@code ms} style ({@code 15m},
 * {@code 30d}) so the existing {@code .env} carries over verbatim. Spring parses
 * these into {@link Duration} via its relaxed duration syntax.
 *
 * @param secret HS256 key for access tokens ({@code JWT_SECRET})
 * @param refreshSecret HS256 key for refresh tokens ({@code JWT_REFRESH_SECRET})
 * @param accessExpiry access token lifetime (default 15m)
 * @param refreshExpiry refresh token lifetime (default 30d)
 */
@ConfigurationProperties(prefix = "app.jwt")
public record JwtProperties(
    String secret, String refreshSecret, Duration accessExpiry, Duration refreshExpiry) {

  public JwtProperties {
    if (accessExpiry == null) {
      accessExpiry = Duration.ofMinutes(15);
    }
    if (refreshExpiry == null) {
      refreshExpiry = Duration.ofDays(30);
    }
  }
}
