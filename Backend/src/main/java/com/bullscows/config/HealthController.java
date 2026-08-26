package com.bullscows.config;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Health check endpoint.
 *
 * <p>The React client pings this on mount as a cold-start warm-up (see
 * {@code Frontend/src/hooks/useSocket.js}). The response body must stay
 * byte-for-byte identical to the Express implementation in {@code app.js}:
 *
 * <pre>{"status":"OK","message":"Server is running"}</pre>
 *
 * <p>A {@link LinkedHashMap} is used rather than a record or {@code Map.of}
 * so that key order is deterministic and matches the original.
 */
@RestController
public class HealthController {

  @GetMapping("/health")
  public ResponseEntity<Map<String, String>> health() {
    Map<String, String> body = new LinkedHashMap<>();
    body.put("status", "OK");
    body.put("message", "Server is running");
    return ResponseEntity.ok(body);
  }
}
