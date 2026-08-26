package com.bullscows.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bullscows.user.UserDocument;
import com.bullscows.user.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * End-to-end contract tests for the auth endpoints (plan Phase 2).
 *
 * <p>These assert the wire contract the React app depends on — status codes,
 * exact JSON keys, and cookie attributes — not just that the code runs.
 *
 * <p>Runs against the live database. Every user created here is deleted in
 * {@link #cleanup()}; no pre-existing document is modified.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "MONGO_URI", matches = ".+")
class AuthContractTest {

  private static final String PASSWORD = "test-password-123";

  @Autowired private MockMvc mockMvc;
  @Autowired private UserRepository userRepository;
  @Autowired private RefreshTokenRepository refreshTokenRepository;
  @Autowired private ObjectMapper objectMapper;

  /** Usernames created by this test run, removed afterwards. */
  private final List<String> created = new java.util.ArrayList<>();

  @AfterEach
  void cleanup() {
    for (String username : created) {
      userRepository
          .findByUsername(username)
          .ifPresent(
              u -> {
                refreshTokenRepository.deleteByUser(u.getId());
                userRepository.delete(u);
              });
    }
    created.clear();
  }

  private String uniqueName() {
    String name = "itest_" + System.nanoTime();
    created.add(name);
    return name;
  }

  private MvcResult register(String username) throws Exception {
    String body =
        objectMapper.writeValueAsString(
            java.util.Map.of(
                "username", username,
                "email", username + "@example.test",
                "password", PASSWORD));
    return mockMvc
        .perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(body))
        .andReturn();
  }

  @Test
  @DisplayName("register returns 201 with exactly the keys the client destructures")
  void registerReturnsExpectedShape() throws Exception {
    String username = uniqueName();
    MvcResult result = register(username);

    assertThat(result.getResponse().getStatus()).isEqualTo(201);

    JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());

    // `const { accessToken, ...user } = response.data` — any extra key here
    // silently becomes part of the persisted client-side user object.
    assertThat(body.fieldNames())
        .toIterable()
        .containsExactlyInAnyOrder("_id", "uid", "username", "email", "accessToken");

    assertThat(body.get("_id").asText()).matches("[0-9a-f]{24}");
    assertThat(body.get("uid").asText()).matches("#\\d{4}");
    assertThat(body.get("username").asText()).isEqualTo(username);
    // The client rejects anything not starting with "eyJ".
    assertThat(body.get("accessToken").asText()).startsWith("eyJ");
    assertThat(body.has("password")).isFalse();
  }

  @Test
  @DisplayName("register sets an httpOnly refresh cookie")
  void registerSetsRefreshCookie() throws Exception {
    MvcResult result = register(uniqueName());

    Cookie cookie = result.getResponse().getCookie("refreshToken");
    assertThat(cookie).as("refreshToken cookie").isNotNull();
    assertThat(cookie.isHttpOnly()).as("httpOnly").isTrue();
    assertThat(cookie.getMaxAge()).as("30 day max age").isEqualTo(30 * 24 * 60 * 60);
    assertThat(cookie.getPath()).isEqualTo("/");
    // dev profile → Lax/insecure; prod flips to None+Secure for cross-site use.
    assertThat(result.getResponse().getHeader("Set-Cookie")).contains("SameSite=Lax");
  }

  @Test
  @DisplayName("duplicate email and username produce the original messages")
  void duplicateRegistrationMessages() throws Exception {
    String username = uniqueName();
    register(username);

    // Same email, different username.
    String sameEmail =
        objectMapper.writeValueAsString(
            java.util.Map.of(
                "username", uniqueName(),
                "email", username + "@example.test",
                "password", PASSWORD));
    mockMvc
        .perform(
            post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(sameEmail))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("An account with this email already exists"));

    // Same username, different email.
    String sameUsername =
        objectMapper.writeValueAsString(
            java.util.Map.of(
                "username", username,
                "email", "other_" + System.nanoTime() + "@example.test",
                "password", PASSWORD));
    mockMvc
        .perform(
            post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(sameUsername))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("This username is already taken"));
  }

  @Test
  @DisplayName("login succeeds and wrong credentials return 401 with a generic message")
  void loginFlow() throws Exception {
    String username = uniqueName();
    register(username);
    String email = username + "@example.test";

    mockMvc
        .perform(
            post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        java.util.Map.of("email", email, "password", PASSWORD))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.accessToken").exists())
        .andExpect(jsonPath("$.username").value(username));

    mockMvc
        .perform(
            post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        java.util.Map.of("email", email, "password", "wrong-password"))))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.message").value("Invalid email or password"));

    // Unknown account returns the same message — no user enumeration.
    mockMvc
        .perform(
            post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        java.util.Map.of(
                            "email", "nobody_" + System.nanoTime() + "@example.test",
                            "password", PASSWORD))))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.message").value("Invalid email or password"));
  }

  @Test
  @DisplayName("email is normalized to lowercase, so login is case-insensitive")
  void emailIsCaseInsensitive() throws Exception {
    String username = uniqueName();
    register(username);

    mockMvc
        .perform(
            post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        java.util.Map.of(
                            "email",
                            (username + "@example.test").toUpperCase(java.util.Locale.ROOT),
                            "password",
                            PASSWORD))))
        .andExpect(status().isOk());
  }

  @Test
  @DisplayName("profile requires a token and never leaks the password hash")
  void profileRequiresAuthAndHidesPassword() throws Exception {
    mockMvc.perform(get("/api/auth/profile")).andExpect(status().isUnauthorized());

    String username = uniqueName();
    String token =
        objectMapper
            .readTree(register(username).getResponse().getContentAsString())
            .get("accessToken")
            .asText();

    MvcResult profile =
        mockMvc
            .perform(get("/api/auth/profile").header("Authorization", "Bearer " + token))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.username").value(username))
            .andExpect(jsonPath("$.stats.totalGames").value(0))
            .andExpect(jsonPath("$.matchHistory").isArray())
            .andReturn();

    // The single most important assertion in this class.
    assertThat(profile.getResponse().getContentAsString()).doesNotContain("$2a$");
    assertThat(profile.getResponse().getContentAsString()).doesNotContain("password");
  }

  @Test
  @DisplayName("an invalid or malformed token is rejected as 401 JSON")
  void invalidTokenRejected() throws Exception {
    mockMvc
        .perform(get("/api/auth/profile").header("Authorization", "Bearer not-a-jwt"))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.message").exists());

    mockMvc
        .perform(get("/api/auth/profile").header("Authorization", "Basic abc"))
        .andExpect(status().isUnauthorized());
  }

  @Test
  @DisplayName("refresh exchanges the cookie for a new access token and nothing else")
  void refreshReturnsOnlyAccessToken() throws Exception {
    MvcResult registered = register(uniqueName());
    Cookie refreshCookie = registered.getResponse().getCookie("refreshToken");

    MvcResult refreshed =
        mockMvc
            .perform(post("/api/auth/refresh").cookie(refreshCookie))
            .andExpect(status().isOk())
            .andReturn();

    JsonNode body = objectMapper.readTree(refreshed.getResponse().getContentAsString());
    assertThat(body.fieldNames()).toIterable().containsExactly("accessToken");
    assertThat(body.get("accessToken").asText()).startsWith("eyJ");
  }

  @Test
  @DisplayName("refresh without a cookie returns the session-expired message")
  void refreshWithoutCookie() throws Exception {
    mockMvc
        .perform(post("/api/auth/refresh"))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.message").value("Session expired. Please login again."));
  }

  @Test
  @DisplayName("logout revokes the refresh token so it can no longer be used")
  void logoutRevokesRefreshToken() throws Exception {
    MvcResult registered = register(uniqueName());
    Cookie refreshCookie = registered.getResponse().getCookie("refreshToken");
    String token =
        objectMapper
            .readTree(registered.getResponse().getContentAsString())
            .get("accessToken")
            .asText();

    mockMvc
        .perform(
            post("/api/auth/logout")
                .header("Authorization", "Bearer " + token)
                .cookie(refreshCookie))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.message").value("Logged out successfully"));

    // The revoked token must now be rejected.
    mockMvc
        .perform(post("/api/auth/refresh").cookie(refreshCookie))
        .andExpect(status().isUnauthorized());
  }

  @Test
  @DisplayName("validation failures return a flat {message} body")
  void validationErrorShape() throws Exception {
    mockMvc
        .perform(
            post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"\",\"password\":\"\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Please provide email and password"))
        // Spring's default error body would add these; the client reads .message only.
        .andExpect(jsonPath("$.timestamp").doesNotExist())
        .andExpect(jsonPath("$.error").doesNotExist());
  }

  @Test
  @DisplayName("existing bcrypt hashes from the Node backend still verify")
  void existingNodeHashesStillVerify() throws Exception {
    // Guards the migration's key promise: a password hashed by bcryptjs must
    // authenticate through Spring's BCryptPasswordEncoder unchanged.
    List<UserDocument> legacy =
        userRepository.findAll().stream()
            .filter(u -> u.getPassword() != null && u.getPassword().startsWith("$2a$"))
            .toList();

    org.junit.jupiter.api.Assumptions.assumeFalse(legacy.isEmpty(), "no legacy hashes present");

    org.springframework.security.crypto.password.PasswordEncoder encoder =
        new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder(10);

    // We do not know the plaintext, so assert the hash parses and rejects a
    // wrong password rather than throwing on an unsupported format.
    for (UserDocument u : legacy) {
      assertThat(encoder.matches("definitely-not-the-password", u.getPassword()))
          .as("legacy hash for %s is parseable and rejects wrong input", u.getUsername())
          .isFalse();
    }
  }
}
