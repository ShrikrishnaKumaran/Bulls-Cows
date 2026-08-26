package com.bullscows.common.exception;

import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Translates exceptions into the flat error shape the React app expects.
 *
 * <p>Every error the Express API produced looked like:
 *
 * <pre>{"message": "..."}</pre>
 *
 * <p>and the frontend reads exactly that via {@code error.response.data.message}
 * (see {@code useAuthStore.js}). Spring's default error body is
 * {@code {timestamp, status, error, path}} with no {@code message}, which would
 * make every error surface in the UI as a generic fallback string. This advice
 * exists to prevent that drift.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

  private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

  @ExceptionHandler(ApiException.class)
  public ResponseEntity<Map<String, String>> handleApiException(ApiException ex) {
    return ResponseEntity.status(ex.getStatus()).body(Map.of("message", ex.getMessage()));
  }

  /**
   * Bean Validation failures.
   *
   * <p>Returns the first field message rather than a list, matching the single
   * -string responses produced by {@code validationMiddleware.js}.
   */
  @ExceptionHandler(MethodArgumentNotValidException.class)
  public ResponseEntity<Map<String, String>> handleValidation(MethodArgumentNotValidException ex) {
    String message =
        ex.getBindingResult().getFieldErrors().stream()
            .findFirst()
            .map(e -> e.getDefaultMessage() == null ? "Invalid request" : e.getDefaultMessage())
            .orElse("Invalid request");
    return ResponseEntity.badRequest().body(Map.of("message", message));
  }

  /**
   * Unmatched routes.
   *
   * <p>Express ended its middleware chain with a 404 handler returning
   * {@code {"message": "Route not found"}}. Spring instead raises
   * {@link org.springframework.web.servlet.resource.NoResourceFoundException},
   * which would otherwise fall through to the catch-all below and surface as a
   * misleading 500.
   */
  @ExceptionHandler(org.springframework.web.servlet.resource.NoResourceFoundException.class)
  public ResponseEntity<Map<String, String>> handleNotFound(
      org.springframework.web.servlet.resource.NoResourceFoundException ex) {
    return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("message", "Route not found"));
  }

  /**
   * A path variable or query parameter that cannot be converted (for example a
   * non-numeric value where a number is expected). Client error, not server.
   */
  @ExceptionHandler(org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class)
  public ResponseEntity<Map<String, String>> handleTypeMismatch(
      org.springframework.web.method.annotation.MethodArgumentTypeMismatchException ex) {
    return ResponseEntity.badRequest().body(Map.of("message", "Invalid request"));
  }

  /** A malformed or absent JSON body. */
  @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
  public ResponseEntity<Map<String, String>> handleUnreadableBody(
      org.springframework.http.converter.HttpMessageNotReadableException ex) {
    return ResponseEntity.badRequest().body(Map.of("message", "Invalid request body"));
  }

  /** Catch-all. Logs the cause but never leaks internals to the client. */
  @ExceptionHandler(Exception.class)
  public ResponseEntity<Map<String, String>> handleUnexpected(Exception ex) {
    log.error("Unhandled exception", ex);
    return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
        .body(Map.of("message", "Internal server error"));
  }
}
