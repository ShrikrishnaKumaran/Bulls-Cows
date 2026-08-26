package com.bullscows.game.state;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * Integration tests for {@link PresenceStore} (plan Phase 4, task 27).
 *
 * <p>The behavior that matters is the multi-device rule the Node
 * {@code userSockets} map implemented: a user goes offline only when their
 * <i>last</i> session closes. Getting this wrong would mark players offline
 * when they close one of two tabs — and, worse, trigger a disconnect forfeit
 * mid-match.
 */
@SpringBootTest
@ActiveProfiles("dev")
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "MONGO_URI", matches = ".+")
class PresenceStoreTest {

  @Autowired private PresenceStore presence;
  @Autowired private StringRedisTemplate redis;

  private final List<String> users = new ArrayList<>();
  private final List<String> sessions = new ArrayList<>();

  @AfterEach
  void cleanup() {
    users.forEach(u -> redis.delete("presence:user:" + u));
    sessions.forEach(s -> redis.delete("presence:session:" + s));
    users.clear();
    sessions.clear();
  }

  private String newUser() {
    String id = "u" + System.nanoTime();
    users.add(id);
    return id;
  }

  private String newSession(String suffix) {
    String id = "s" + System.nanoTime() + suffix;
    sessions.add(id);
    return id;
  }

  @Test
  @DisplayName("first session brings a user online, last one takes them offline")
  void firstAndLastSessionTransitions() {
    String user = newUser();
    String session = newSession("a");

    assertThat(presence.isOnline(user)).isFalse();

    assertThat(presence.addSession(user, session)).as("first session").isTrue();
    assertThat(presence.isOnline(user)).isTrue();

    assertThat(presence.removeSession(user, session)).as("last session").isTrue();
    assertThat(presence.isOnline(user)).isFalse();
  }

  @Test
  @DisplayName("closing one of several tabs does not take the user offline")
  void multiDeviceStaysOnline() {
    String user = newUser();
    String tabA = newSession("a");
    String tabB = newSession("b");

    assertThat(presence.addSession(user, tabA)).isTrue();
    // Second connection is not a transition to online.
    assertThat(presence.addSession(user, tabB)).as("already online").isFalse();
    assertThat(presence.sessionsOf(user)).containsExactlyInAnyOrder(tabA, tabB);

    // Closing one tab must NOT report "went offline".
    assertThat(presence.removeSession(user, tabA)).as("still has a session").isFalse();
    assertThat(presence.isOnline(user)).isTrue();

    assertThat(presence.removeSession(user, tabB)).as("now truly offline").isTrue();
    assertThat(presence.isOnline(user)).isFalse();
  }

  @Test
  @DisplayName("a session resolves back to its owning user")
  void sessionResolvesToUser() {
    String user = newUser();
    String session = newSession("a");

    presence.addSession(user, session);
    assertThat(presence.userForSession(session)).isEqualTo(user);

    presence.removeSession(user, session);
    assertThat(presence.userForSession(session)).isNull();
  }

  @Test
  @DisplayName("adding the same session twice is idempotent")
  void duplicateSessionIsIdempotent() {
    String user = newUser();
    String session = newSession("a");

    presence.addSession(user, session);
    presence.addSession(user, session);

    assertThat(presence.sessionsOf(user)).hasSize(1);
    // One removal is still enough to go offline.
    assertThat(presence.removeSession(user, session)).isTrue();
  }

  @Test
  @DisplayName("removing an unknown session reports offline without error")
  void removingUnknownSession() {
    String user = newUser();

    assertThat(presence.removeSession(user, newSession("ghost"))).isTrue();
    assertThat(presence.isOnline(user)).isFalse();
  }

  @Test
  @DisplayName("users are tracked independently")
  void usersAreIndependent() {
    String alice = newUser();
    String bob = newUser();

    presence.addSession(alice, newSession("a"));

    assertThat(presence.isOnline(alice)).isTrue();
    assertThat(presence.isOnline(bob)).isFalse();
    assertThat(presence.sessionsOf(bob)).isEmpty();
  }

  @Test
  @DisplayName("presence keys carry a TTL so orphaned sessions expire")
  void presenceHasTtl() {
    String user = newUser();
    String session = newSession("a");
    presence.addSession(user, session);

    assertThat(redis.getExpire("presence:user:" + user)).isNotNull().isGreaterThan(0);
    assertThat(redis.getExpire("presence:session:" + session)).isNotNull().isGreaterThan(0);
  }
}
