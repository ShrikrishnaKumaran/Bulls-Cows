package com.bullscows.common.exception;

import org.springframework.http.HttpStatus;

/**
 * A failure that maps directly onto an HTTP status and a client-facing message.
 *
 * <p>The Express controllers hand-rolled this pattern — catch, translate to a
 * friendly message, pick a status. Centralizing it here keeps the exact status
 * codes and wording the React app already depends on.
 */
public class ApiException extends RuntimeException {

  private final HttpStatus status;

  public ApiException(HttpStatus status, String message) {
    super(message);
    this.status = status;
  }

  public HttpStatus getStatus() {
    return status;
  }

  public static ApiException badRequest(String message) {
    return new ApiException(HttpStatus.BAD_REQUEST, message);
  }

  public static ApiException unauthorized(String message) {
    return new ApiException(HttpStatus.UNAUTHORIZED, message);
  }

  public static ApiException notFound(String message) {
    return new ApiException(HttpStatus.NOT_FOUND, message);
  }
}
