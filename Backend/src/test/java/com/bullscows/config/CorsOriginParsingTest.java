package com.bullscows.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * Unit tests for CLIENT_URL parsing (plan Phase 0, task 5).
 *
 * <p>Mirrors the Express {@code getAllowedOrigins()} comma-split, and pins the
 * trailing-slash normalization that fixes a latent bug in the original: the
 * deployed CLIENT_URL ends with "/" but browsers send Origin without one, so
 * the Express {@code allowedOrigins.includes(origin)} check never matched that
 * entry.
 */
class CorsOriginParsingTest {

  @Test
  void splitsCommaSeparatedOriginsAndTrimsWhitespace() {
    assertThat(CorsConfig.parseOrigins("http://localhost:5173, https://example.com"))
        .containsExactly("http://localhost:5173", "https://example.com");
  }

  @Test
  void stripsTrailingSlashSoOriginHeaderMatches() {
    // The real deployed value from Backend/.env.production.
    assertThat(CorsConfig.parseOrigins("https://bulls-cows-pied.vercel.app/"))
        .containsExactly("https://bulls-cows-pied.vercel.app");
  }

  @Test
  void ignoresEmptySegments() {
    assertThat(CorsConfig.parseOrigins("http://a.com,,  ,http://b.com"))
        .containsExactly("http://a.com", "http://b.com");
  }
}
