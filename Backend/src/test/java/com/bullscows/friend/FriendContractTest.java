package com.bullscows.friend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bullscows.auth.RefreshTokenRepository;
import com.bullscows.user.UserDocument;
import com.bullscows.user.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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
 * End-to-end contract tests for the friend endpoints (plan Phase 3).
 *
 * <p>Exercises the full lifecycle through HTTP with real JWTs, asserting the
 * populated response shapes the React app reads — notably that
 * {@code request.from} is a nested user object, since {@code ProfilePage.jsx}
 * does {@code const user = request.from} and then reads {@code user._id}.
 *
 * <p>Creates its own throwaway users and deletes them afterwards; no
 * pre-existing account is read or modified.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "MONGO_URI", matches = ".+")
class FriendContractTest {

  private static final String PASSWORD = "test-password-123";

  @Autowired private MockMvc mockMvc;
  @Autowired private UserRepository userRepository;
  @Autowired private RefreshTokenRepository refreshTokenRepository;
  @Autowired private ObjectMapper objectMapper;

  private final List<String> created = new ArrayList<>();

  /** A registered test user with their bearer token. */
  private record TestUser(String id, String uid, String username, String token) {}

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

  private TestUser newUser() throws Exception {
    String username = "ftest_" + System.nanoTime();
    created.add(username);

    String body =
        objectMapper.writeValueAsString(
            Map.of(
                "username", username,
                "email", username + "@example.test",
                "password", PASSWORD));

    MvcResult result =
        mockMvc
            .perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isCreated())
            .andReturn();

    JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
    return new TestUser(
        json.get("_id").asText(),
        json.get("uid").asText(),
        username,
        json.get("accessToken").asText());
  }

  private MvcResult postAs(TestUser user, String path, Object body) throws Exception {
    return mockMvc
        .perform(
            post(path)
                .header("Authorization", "Bearer " + user.token())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body)))
        .andReturn();
  }

  private JsonNode getAs(TestUser user, String path) throws Exception {
    MvcResult result =
        mockMvc
            .perform(get(path).header("Authorization", "Bearer " + user.token()))
            .andExpect(status().isOk())
            .andReturn();
    return objectMapper.readTree(result.getResponse().getContentAsString());
  }

  // ── Auth ────────────────────────────────────────────────────────────────

  @Test
  @DisplayName("every friend route requires authentication")
  void routesAreProtected() throws Exception {
    mockMvc.perform(get("/api/friends")).andExpect(status().isUnauthorized());
    mockMvc.perform(get("/api/friends/requests")).andExpect(status().isUnauthorized());
    mockMvc.perform(get("/api/friends/search?q=abc")).andExpect(status().isUnauthorized());
    mockMvc.perform(post("/api/friends/request")).andExpect(status().isUnauthorized());
    mockMvc.perform(delete("/api/friends/abc")).andExpect(status().isUnauthorized());
  }

  // ── Search ──────────────────────────────────────────────────────────────

  @Test
  @DisplayName("search finds by username and excludes the caller")
  void searchExcludesSelf() throws Exception {
    TestUser alice = newUser();
    TestUser bob = newUser();

    JsonNode results = getAs(alice, "/api/friends/search?q=" + bob.username());

    assertThat(results.isArray()).isTrue();
    List<String> ids = new ArrayList<>();
    results.forEach(n -> ids.add(n.get("_id").asText()));
    assertThat(ids).contains(bob.id()).doesNotContain(alice.id());

    JsonNode first = results.get(0);
    assertThat(first.has("uid")).isTrue();
    assertThat(first.has("username")).isTrue();
    assertThat(first.has("isOnline")).isTrue();
    assertThat(first.get("stats").has("totalGames")).isTrue();
  }

  @Test
  @DisplayName("a short query returns 400 with the original message")
  void shortQueryRejected() throws Exception {
    TestUser alice = newUser();

    mockMvc
        .perform(
            get("/api/friends/search?q=a").header("Authorization", "Bearer " + alice.token()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Search query must be at least 2 characters"));
  }

  @Test
  @DisplayName("regex metacharacters in a query are treated literally, not as a pattern")
  void searchEscapesRegex() throws Exception {
    TestUser alice = newUser();

    // The Node version interpolated raw input into $regex, so '(' threw a 500.
    mockMvc
        .perform(
            get("/api/friends/search?q=" + java.net.URLEncoder.encode("a(b", "UTF-8"))
                .header("Authorization", "Bearer " + alice.token()))
        .andExpect(status().isOk());
  }

  // ── Request lifecycle ───────────────────────────────────────────────────

  @Test
  @DisplayName("send request appears as populated incoming/outgoing on both sides")
  void sendRequestPopulatesBothSides() throws Exception {
    TestUser alice = newUser();
    TestUser bob = newUser();

    MvcResult sent = postAs(alice, "/api/friends/request", Map.of("targetUid", bob.uid()));
    assertThat(sent.getResponse().getStatus()).isEqualTo(200);
    JsonNode sentBody = objectMapper.readTree(sent.getResponse().getContentAsString());
    assertThat(sentBody.get("success").asBoolean()).isTrue();
    assertThat(sentBody.get("message").asText()).isEqualTo("Friend request sent");
    assertThat(sentBody.get("targetUser").get("uid").asText()).isEqualTo(bob.uid());

    // Bob sees a populated incoming request: request.from must be an object.
    JsonNode bobRequests = getAs(bob, "/api/friends/requests");
    assertThat(bobRequests.get("incoming")).hasSize(1);
    JsonNode from = bobRequests.get("incoming").get(0).get("from");
    assertThat(from.isObject()).as("request.from must be populated, not an id").isTrue();
    assertThat(from.get("_id").asText()).isEqualTo(alice.id());
    assertThat(from.get("username").asText()).isEqualTo(alice.username());
    assertThat(from.get("uid").asText()).isEqualTo(alice.uid());
    assertThat(bobRequests.get("incoming").get(0).get("status").asText()).isEqualTo("pending");

    // Alice sees the mirrored outgoing request.
    JsonNode aliceRequests = getAs(alice, "/api/friends/requests");
    assertThat(aliceRequests.get("outgoing")).hasSize(1);
    assertThat(aliceRequests.get("outgoing").get(0).get("to").get("_id").asText())
        .isEqualTo(bob.id());
  }

  @Test
  @DisplayName("accept makes both users friends of each other")
  void acceptCreatesBidirectionalFriendship() throws Exception {
    TestUser alice = newUser();
    TestUser bob = newUser();

    postAs(alice, "/api/friends/request", Map.of("targetUid", bob.uid()));

    MvcResult accepted =
        postAs(bob, "/api/friends/accept", Map.of("requesterId", alice.id()));
    assertThat(accepted.getResponse().getStatus()).isEqualTo(200);
    JsonNode body = objectMapper.readTree(accepted.getResponse().getContentAsString());
    assertThat(body.get("message").asText()).isEqualTo("Friend request accepted");
    assertThat(body.get("friend").get("_id").asText()).isEqualTo(alice.id());

    // Both directions, and the pending lists are now empty.
    assertThat(getAs(alice, "/api/friends")).hasSize(1);
    assertThat(getAs(alice, "/api/friends").get(0).get("_id").asText()).isEqualTo(bob.id());
    assertThat(getAs(bob, "/api/friends").get(0).get("_id").asText()).isEqualTo(alice.id());

    assertThat(getAs(bob, "/api/friends/requests").get("incoming")).isEmpty();
    assertThat(getAs(alice, "/api/friends/requests").get("outgoing")).isEmpty();
  }

  @Test
  @DisplayName("a mutual request auto-accepts instead of stacking a duplicate")
  void mutualRequestAutoAccepts() throws Exception {
    TestUser alice = newUser();
    TestUser bob = newUser();

    postAs(alice, "/api/friends/request", Map.of("targetUid", bob.uid()));
    // Bob now requests Alice back — the Node service accepts rather than queueing.
    MvcResult result = postAs(bob, "/api/friends/request", Map.of("targetUid", alice.uid()));

    assertThat(result.getResponse().getStatus()).isEqualTo(200);
    assertThat(objectMapper.readTree(result.getResponse().getContentAsString()).get("message").asText())
        .isEqualTo("Friend request accepted");

    assertThat(getAs(alice, "/api/friends")).hasSize(1);
    assertThat(getAs(bob, "/api/friends")).hasSize(1);
    assertThat(getAs(bob, "/api/friends/requests").get("incoming")).isEmpty();
    assertThat(getAs(bob, "/api/friends/requests").get("outgoing")).isEmpty();
  }

  @Test
  @DisplayName("reject clears the request on both sides without friending")
  void rejectClearsBothSides() throws Exception {
    TestUser alice = newUser();
    TestUser bob = newUser();

    postAs(alice, "/api/friends/request", Map.of("targetUid", bob.uid()));

    MvcResult rejected = postAs(bob, "/api/friends/reject", Map.of("requesterId", alice.id()));
    assertThat(rejected.getResponse().getStatus()).isEqualTo(200);
    assertThat(objectMapper.readTree(rejected.getResponse().getContentAsString()).get("message").asText())
        .isEqualTo("Friend request rejected");

    assertThat(getAs(bob, "/api/friends/requests").get("incoming")).isEmpty();
    assertThat(getAs(alice, "/api/friends/requests").get("outgoing")).isEmpty();
    assertThat(getAs(alice, "/api/friends")).isEmpty();
    assertThat(getAs(bob, "/api/friends")).isEmpty();
  }

  @Test
  @DisplayName("cancel withdraws an outgoing request from both sides")
  void cancelWithdrawsRequest() throws Exception {
    TestUser alice = newUser();
    TestUser bob = newUser();

    postAs(alice, "/api/friends/request", Map.of("targetUid", bob.uid()));

    MvcResult cancelled = postAs(alice, "/api/friends/cancel", Map.of("targetId", bob.id()));
    assertThat(cancelled.getResponse().getStatus()).isEqualTo(200);
    assertThat(objectMapper.readTree(cancelled.getResponse().getContentAsString()).get("message").asText())
        .isEqualTo("Friend request cancelled");

    assertThat(getAs(alice, "/api/friends/requests").get("outgoing")).isEmpty();
    assertThat(getAs(bob, "/api/friends/requests").get("incoming")).isEmpty();
  }

  @Test
  @DisplayName("removing a friend is bidirectional")
  void removeFriendIsBidirectional() throws Exception {
    TestUser alice = newUser();
    TestUser bob = newUser();

    postAs(alice, "/api/friends/request", Map.of("targetUid", bob.uid()));
    postAs(bob, "/api/friends/accept", Map.of("requesterId", alice.id()));

    mockMvc
        .perform(
            delete("/api/friends/" + bob.id())
                .header("Authorization", "Bearer " + alice.token()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.message").value("Friend removed"));

    assertThat(getAs(alice, "/api/friends")).isEmpty();
    assertThat(getAs(bob, "/api/friends")).as("removal must apply to both sides").isEmpty();
  }

  // ── Error cases ─────────────────────────────────────────────────────────

  @Test
  @DisplayName("duplicate, self, and already-friends requests are rejected as before")
  void requestErrorMessages() throws Exception {
    TestUser alice = newUser();
    TestUser bob = newUser();

    // Self-request.
    MvcResult self = postAs(alice, "/api/friends/request", Map.of("targetUid", alice.uid()));
    assertThat(self.getResponse().getStatus()).isEqualTo(400);
    assertThat(objectMapper.readTree(self.getResponse().getContentAsString()).get("message").asText())
        .isEqualTo("Cannot send friend request to yourself");

    // Unknown uid.
    MvcResult unknown = postAs(alice, "/api/friends/request", Map.of("targetUid", "#0000"));
    assertThat(unknown.getResponse().getStatus()).isEqualTo(400);
    assertThat(objectMapper.readTree(unknown.getResponse().getContentAsString()).get("message").asText())
        .isEqualTo("User not found");

    // Duplicate outgoing request.
    postAs(alice, "/api/friends/request", Map.of("targetUid", bob.uid()));
    MvcResult duplicate = postAs(alice, "/api/friends/request", Map.of("targetUid", bob.uid()));
    assertThat(duplicate.getResponse().getStatus()).isEqualTo(400);
    assertThat(objectMapper.readTree(duplicate.getResponse().getContentAsString()).get("message").asText())
        .isEqualTo("Friend request already sent");

    // Already friends.
    postAs(bob, "/api/friends/accept", Map.of("requesterId", alice.id()));
    MvcResult already = postAs(alice, "/api/friends/request", Map.of("targetUid", bob.uid()));
    assertThat(already.getResponse().getStatus()).isEqualTo(400);
    assertThat(objectMapper.readTree(already.getResponse().getContentAsString()).get("message").asText())
        .isEqualTo("Already friends with this user");
  }

  @Test
  @DisplayName("accepting a request that does not exist returns 400")
  void acceptMissingRequest() throws Exception {
    TestUser alice = newUser();
    TestUser bob = newUser();

    MvcResult result = postAs(bob, "/api/friends/accept", Map.of("requesterId", alice.id()));

    assertThat(result.getResponse().getStatus()).isEqualTo(400);
    assertThat(objectMapper.readTree(result.getResponse().getContentAsString()).get("message").asText())
        .isEqualTo("Friend request not found");
  }

  @Test
  @DisplayName("a malformed id is a 400, not a 500")
  void malformedIdIsBadRequest() throws Exception {
    TestUser alice = newUser();

    MvcResult result = postAs(alice, "/api/friends/accept", Map.of("requesterId", "not-an-objectid"));
    assertThat(result.getResponse().getStatus()).isEqualTo(400);
  }

  // ── Profile lookups ─────────────────────────────────────────────────────

  @Test
  @DisplayName("lookup by uid returns a public profile and 404s when unknown")
  void lookupByUid() throws Exception {
    TestUser alice = newUser();
    TestUser bob = newUser();

    // '#' cannot be written inline: MockMvc would parse it as a URI fragment
    // and truncate the path. Building the URI explicitly reproduces what
    // Tomcat hands the dispatcher after decoding the client's %23.
    MvcResult found =
        mockMvc
            .perform(
                get(java.net.URI.create("/api/friends/user/" + bob.uid().replace("#", "%23")))
                    .header("Authorization", "Bearer " + alice.token()))
            .andExpect(status().isOk())
            .andReturn();

    JsonNode profile = objectMapper.readTree(found.getResponse().getContentAsString());
    assertThat(profile.get("_id").asText()).isEqualTo(bob.id());
    assertThat(profile.get("username").asText()).isEqualTo(bob.username());
    assertThat(profile.get("uid").asText()).isEqualTo(bob.uid());
    assertThat(profile.get("stats").has("losses")).isTrue();
    assertThat(profile.has("email")).as("public profile must not expose email").isFalse();

    mockMvc
        .perform(
            get(java.net.URI.create("/api/friends/user/%230000"))
                .header("Authorization", "Bearer " + alice.token()))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.message").value("User not found"));
  }

  @Test
  @DisplayName("profile by id reports the caller's relationship flags")
  void profileByIdIncludesRelationshipFlags() throws Exception {
    TestUser alice = newUser();
    TestUser bob = newUser();

    JsonNode before = getAs(alice, "/api/friends/profile/" + bob.id());
    assertThat(before.get("isFriend").asBoolean()).isFalse();
    assertThat(before.get("hasPendingRequest").asBoolean()).isFalse();
    assertThat(before.get("hasIncomingRequest").asBoolean()).isFalse();
    assertThat(before.get("isSelf").asBoolean()).isFalse();

    postAs(alice, "/api/friends/request", Map.of("targetUid", bob.uid()));

    assertThat(getAs(alice, "/api/friends/profile/" + bob.id()).get("hasPendingRequest").asBoolean())
        .isTrue();
    assertThat(getAs(bob, "/api/friends/profile/" + alice.id()).get("hasIncomingRequest").asBoolean())
        .isTrue();

    postAs(bob, "/api/friends/accept", Map.of("requesterId", alice.id()));
    JsonNode after = getAs(alice, "/api/friends/profile/" + bob.id());
    assertThat(after.get("isFriend").asBoolean()).isTrue();
    assertThat(after.get("hasPendingRequest").asBoolean()).isFalse();

    assertThat(getAs(alice, "/api/friends/profile/" + alice.id()).get("isSelf").asBoolean()).isTrue();
  }

  @Test
  @DisplayName("an unmatched route is a 404, matching the Express 404 handler")
  void unmatchedRouteIsNotFound() throws Exception {
    TestUser alice = newUser();

    // A trailing empty segment previously fell through to the catch-all
    // handler and surfaced as a misleading 500.
    mockMvc
        .perform(get("/api/friends/user/").header("Authorization", "Bearer " + alice.token()))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.message").value("Route not found"));
  }

  @Test
  @DisplayName("empty friends list and requests serialize as empty collections")
  void emptyCollections() throws Exception {
    TestUser alice = newUser();

    assertThat(getAs(alice, "/api/friends").isArray()).isTrue();
    assertThat(getAs(alice, "/api/friends")).isEmpty();

    JsonNode requests = getAs(alice, "/api/friends/requests");
    assertThat(requests.get("incoming").isArray()).isTrue();
    assertThat(requests.get("outgoing").isArray()).isTrue();
  }

  @Test
  @DisplayName("a deleted friend is skipped rather than breaking the list")
  void danglingFriendReferenceIsSkipped() throws Exception {
    TestUser alice = newUser();
    TestUser bob = newUser();

    postAs(alice, "/api/friends/request", Map.of("targetUid", bob.uid()));
    postAs(bob, "/api/friends/accept", Map.of("requesterId", alice.id()));

    // Delete Bob outright, leaving a dangling id in Alice's friends array —
    // the same situation Mongoose's populate() tolerated by returning null.
    UserDocument bobDoc = userRepository.findByUsername(bob.username()).orElseThrow();
    userRepository.delete(bobDoc);

    assertThat(getAs(alice, "/api/friends")).isEmpty();
    assertThat(getAs(alice, "/api/friends/requests").get("incoming")).isEmpty();
  }
}
