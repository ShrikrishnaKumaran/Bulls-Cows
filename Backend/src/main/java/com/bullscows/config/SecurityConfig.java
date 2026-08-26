package com.bullscows.config;

import com.bullscows.auth.security.JwtAuthenticationFilter;
import com.bullscows.auth.security.RestAuthenticationEntryPoint;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfigurationSource;

/**
 * Stateless security setup replacing the Express middleware stack.
 *
 * <p>Public routes mirror exactly what was reachable without a token in the
 * Node app: the four unauthenticated auth endpoints plus {@code /health} (which
 * the React app pings before login as a cold-start warm-up). Everything else
 * requires a Bearer token, matching {@code router.use(protect)}.
 *
 * <p>CSRF is disabled because the API is token-authenticated and stateless;
 * there is no session cookie for an attacker to ride. The refresh token does
 * live in a cookie, but it is only accepted by {@code POST /api/auth/refresh},
 * which mints a short-lived access token rather than performing any state
 * change on its own.
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

  private final JwtAuthenticationFilter jwtAuthenticationFilter;
  private final RestAuthenticationEntryPoint authenticationEntryPoint;
  private final CorsConfigurationSource corsConfigurationSource;

  public SecurityConfig(
      JwtAuthenticationFilter jwtAuthenticationFilter,
      RestAuthenticationEntryPoint authenticationEntryPoint,
      CorsConfigurationSource corsConfigurationSource) {
    this.jwtAuthenticationFilter = jwtAuthenticationFilter;
    this.authenticationEntryPoint = authenticationEntryPoint;
    this.corsConfigurationSource = corsConfigurationSource;
  }

  /**
   * BCrypt with strength 10, matching {@code bcrypt.genSalt(10)} in
   * {@code authService.js}. Existing {@code $2a$} hashes verify against this,
   * so passwords created by the Node backend keep working.
   */
  @Bean
  public PasswordEncoder passwordEncoder() {
    return new BCryptPasswordEncoder(10);
  }

  @Bean
  public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
    http.cors(cors -> cors.configurationSource(corsConfigurationSource))
        .csrf(csrf -> csrf.disable())
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .exceptionHandling(e -> e.authenticationEntryPoint(authenticationEntryPoint))
        .authorizeHttpRequests(
            auth ->
                auth
                    // Warm-up ping, called before the user is authenticated.
                    .requestMatchers("/health")
                    .permitAll()
                    // Credentials are supplied in the body / refresh cookie.
                    .requestMatchers(
                        HttpMethod.POST,
                        "/api/auth/register",
                        "/api/auth/login",
                        "/api/auth/google",
                        "/api/auth/refresh")
                    .permitAll()
                    // CORS preflight carries no Authorization header.
                    .requestMatchers(HttpMethod.OPTIONS, "/**")
                    .permitAll()
                    .anyRequest()
                    .authenticated())
        .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);

    return http.build();
  }
}
