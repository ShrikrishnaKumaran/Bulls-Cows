package com.bullscows.config;

import java.util.Arrays;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

/**
 * CORS configuration mirroring the Express setup in {@code app.js}.
 *
 * <p>Behavioral parity notes:
 *
 * <ul>
 *   <li>{@code CLIENT_URL} is a comma-separated list, split and trimmed.
 *   <li>Outside production every origin is allowed (the Express version
 *       short-circuits when {@code NODE_ENV !== 'production'}).
 *   <li>{@code allowCredentials} must be true — the refresh token travels in
 *       an httpOnly cookie, so the SPA sends {@code withCredentials: true}.
 * </ul>
 *
 * <p>Note the deployed {@code CLIENT_URL} value carries a trailing slash
 * ({@code https://bulls-cows-pied.vercel.app/}) while browsers send the
 * {@code Origin} header without one. The Express implementation compared these
 * with a plain {@code includes()}, so that entry never actually matched. We
 * normalize trailing slashes here so the intended origin genuinely matches.
 */
@Configuration
public class CorsConfig {

  private static final List<String> ALLOWED_METHODS =
      List.of("GET", "POST", "PUT", "DELETE", "PATCH", "OPTIONS");

  private static final List<String> ALLOWED_HEADERS =
      List.of("Content-Type", "Authorization", "X-Requested-With", "Accept", "Origin");

  private final String clientUrl;
  private final boolean productionProfile;

  public CorsConfig(@Value("${app.client-url}") String clientUrl, Environment environment) {
    this.clientUrl = clientUrl;
    this.productionProfile = Arrays.asList(environment.getActiveProfiles()).contains("prod");
  }

  @Bean
  public CorsConfigurationSource corsConfigurationSource() {
    CorsConfiguration config = new CorsConfiguration();
    config.setAllowCredentials(true);
    config.setAllowedMethods(ALLOWED_METHODS);
    config.setAllowedHeaders(ALLOWED_HEADERS);

    if (productionProfile) {
      config.setAllowedOrigins(parseOrigins(clientUrl));
    } else {
      // Matches the Express dev behavior of allowing any origin. Patterns
      // (not setAllowedOrigins("*")) are required alongside allowCredentials.
      config.setAllowedOriginPatterns(List.of("*"));
    }

    UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
    source.registerCorsConfiguration("/**", config);
    return source;
  }

  /** Splits the comma-separated CLIENT_URL and strips any trailing slash. */
  static List<String> parseOrigins(String raw) {
    return Arrays.stream(raw.split(","))
        .map(String::trim)
        .filter(s -> !s.isEmpty())
        .map(s -> s.endsWith("/") ? s.substring(0, s.length() - 1) : s)
        .toList();
  }
}
