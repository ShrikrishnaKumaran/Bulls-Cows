package com.bullscows.auth.controller;

import com.bullscows.auth.dto.AuthRequests.GoogleLoginRequest;
import com.bullscows.auth.dto.AuthRequests.LoginRequest;
import com.bullscows.auth.dto.AuthRequests.RegisterRequest;
import com.bullscows.auth.dto.AuthResponse;
import com.bullscows.auth.dto.ProfileResponse;
import com.bullscows.auth.security.CurrentUser;
import com.bullscows.auth.service.AuthService;
import com.bullscows.auth.service.AuthService.AuthResult;
import com.bullscows.user.UserDocument;
import jakarta.validation.Valid;
import java.time.Duration;
import java.util.Map;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Auth endpoints, porting {@code routes/auth.js} + {@code authController.js}.
 *
 * <p>The refresh token travels in an httpOnly cookie and the access token in
 * the JSON body — the split the React app already expects. Cookie attributes
 * are reproduced exactly from {@code getCookieOptions()} because they are
 * load-bearing for the deployed setup: the SPA is on Vercel and the API on
 * Railway, so the cookie is cross-site and needs {@code SameSite=None} +
 * {@code Secure} in production. Getting this wrong does not fail loudly — the
 * browser silently drops the cookie and every user is logged out 15 minutes
 * later when their access token expires.
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

  private static final String REFRESH_COOKIE = "refreshToken";
  private static final Duration REFRESH_COOKIE_MAX_AGE = Duration.ofDays(30);

  private final AuthService authService;
  private final boolean production;

  public AuthController(AuthService authService, Environment environment) {
    this.authService = authService;
    this.production = java.util.Arrays.asList(environment.getActiveProfiles()).contains("prod");
  }

  @PostMapping("/register")
  public ResponseEntity<AuthResponse> register(@Valid @RequestBody RegisterRequest request) {
    AuthResult result =
        authService.register(request.username(), request.email(), request.password());
    return respondWithTokens(result, HttpStatus.CREATED);
  }

  @PostMapping("/login")
  public ResponseEntity<AuthResponse> login(@Valid @RequestBody LoginRequest request) {
    AuthResult result = authService.login(request.email(), request.password());
    return respondWithTokens(result, HttpStatus.OK);
  }

  @PostMapping("/google")
  public ResponseEntity<AuthResponse> google(@Valid @RequestBody GoogleLoginRequest request) {
    AuthResult result = authService.googleLogin(request.idToken());
    return respondWithTokens(result, HttpStatus.OK);
  }

  /**
   * Issues a new access token from the refresh cookie.
   *
   * <p>Returns only {@code { accessToken }} — the refresh token is deliberately
   * not rotated, preserving the Node behavior the client's periodic 10-minute
   * refresh loop relies on.
   */
  @PostMapping("/refresh")
  public ResponseEntity<Map<String, String>> refresh(
      @CookieValue(name = REFRESH_COOKIE, required = false) String refreshToken) {
    String accessToken = authService.refreshAccessToken(refreshToken);
    return ResponseEntity.ok(Map.of("accessToken", accessToken));
  }

  @PostMapping("/logout")
  public ResponseEntity<Map<String, String>> logout(
      @CookieValue(name = REFRESH_COOKIE, required = false) String refreshToken) {
    authService.logout(refreshToken);
    // Cleared with the same attributes it was set with, or the browser keeps it.
    return ResponseEntity.ok()
        .header(HttpHeaders.SET_COOKIE, buildRefreshCookie("", Duration.ZERO).toString())
        .body(Map.of("message", "Logged out successfully"));
  }

  @GetMapping("/profile")
  public ResponseEntity<ProfileResponse> profile(@CurrentUser UserDocument user) {
    return ResponseEntity.ok(ProfileResponse.from(user));
  }

  private ResponseEntity<AuthResponse> respondWithTokens(AuthResult result, HttpStatus status) {
    return ResponseEntity.status(status)
        .header(
            HttpHeaders.SET_COOKIE,
            buildRefreshCookie(result.refreshToken(), REFRESH_COOKIE_MAX_AGE).toString())
        .body(AuthResponse.from(result.user(), result.accessToken()));
  }

  private ResponseCookie buildRefreshCookie(String value, Duration maxAge) {
    return ResponseCookie.from(REFRESH_COOKIE, value)
        .httpOnly(true)
        // Secure is required whenever SameSite=None, and https-only in prod.
        .secure(production)
        .sameSite(production ? "None" : "Lax")
        .path("/")
        .maxAge(maxAge)
        .build();
  }
}
