package com.bullscows.auth.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * Request bodies for the auth endpoints.
 *
 * <p>Validation messages are the user-facing strings the Express handlers
 * returned, since the React app surfaces {@code error.response.data.message}
 * verbatim.
 *
 * <p>Rules deliberately match {@code validationMiddleware.js} and the Mongoose
 * schema rather than being tightened: a stricter password policy here would
 * lock out existing accounts.
 */
public final class AuthRequests {

  private AuthRequests() {}

  /** {@code POST /api/auth/register}. */
  public record RegisterRequest(
      @NotBlank(message = "Please provide all required fields") String username,
      @NotBlank(message = "Please provide all required fields") String email,
      @NotBlank(message = "Please provide all required fields") String password) {}

  /** {@code POST /api/auth/login}. */
  public record LoginRequest(
      @NotBlank(message = "Please provide email and password") String email,
      @NotBlank(message = "Please provide email and password") String password) {}

  /** {@code POST /api/auth/google}; body is {@code { idToken }}. */
  public record GoogleLoginRequest(
      @NotBlank(message = "Google ID token is required") String idToken) {}
}
