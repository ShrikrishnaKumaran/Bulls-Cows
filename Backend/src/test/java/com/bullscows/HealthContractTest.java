package com.bullscows;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Contract test for {@code GET /health} (plan Phase 0, task 4).
 *
 * <p>Asserts the exact JSON emitted by the Express implementation:
 *
 * <pre>{"status":"OK","message":"Server is running"}</pre>
 *
 * <p>{@code json(..., true)} makes the comparison strict, so an extra or
 * renamed key fails the test.
 *
 * <p>Loads the full context rather than a {@code @WebMvcTest} slice so that the
 * real security chain applies — the point of the endpoint is that it answers
 * <b>without</b> a token, since {@code useSocket.js} pings it before login as a
 * cold-start warm-up. A slice test would bypass the very rule worth checking.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "MONGO_URI", matches = ".+")
class HealthContractTest {

  @Autowired private MockMvc mockMvc;

  @Test
  @DisplayName("health is public and returns the Express-compatible body")
  void healthIsPublicAndUnchanged() throws Exception {
    mockMvc
        .perform(get("/health"))
        .andExpect(status().isOk())
        .andExpect(content().json("{\"status\":\"OK\",\"message\":\"Server is running\"}", true));
  }
}
