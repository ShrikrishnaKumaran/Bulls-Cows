package com.bullscows;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assumptions.assumeThat;

import com.bullscows.auth.RefreshTokenDocument;
import com.bullscows.room.RoomDocument;
import com.bullscows.user.UserDocument;
import com.bullscows.user.UserRepository;
import java.util.List;
import org.bson.Document;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.IndexInfo;
import org.springframework.test.context.ActiveProfiles;

/**
 * Verifies the Phase 1 documents map correctly onto the <b>real</b> collections
 * (plan task 10).
 *
 * <p>This runs against the live database rather than Testcontainers on purpose:
 * the risk being tested is that Spring's mapping diverges from documents
 * Mongoose actually wrote (missing {@code provider}, Mongoose's {@code __v},
 * subdocument {@code _id}s, the {@code isOnline} key). A synthetic fixture
 * would be written by this same mapping and could not detect that class of bug.
 *
 * <p><b>Strictly read-only.</b> No test here writes, updates, or deletes.
 *
 * <p>Requires {@code MONGO_URI}; skipped automatically when it is absent so CI
 * without credentials stays green.
 */
@SpringBootTest
@ActiveProfiles("dev")
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(
    named = "MONGO_URI",
    matches = ".+")
class MongoMappingParityTest {

  @Autowired private MongoTemplate mongoTemplate;
  @Autowired private UserRepository userRepository;

  @Test
  @DisplayName("users collection maps onto UserDocument without data loss")
  void usersMapCleanly() {
    List<UserDocument> users = userRepository.findAll();
    assumeThat(users).as("live users present").isNotEmpty();

    for (UserDocument u : users) {
      assertThat(u.getId()).as("_id").isNotNull();
      assertThat(u.getUsername()).as("username").isNotBlank();
      assertThat(u.getEmail()).as("email").isNotBlank();
      assertThat(u.getUid()).as("uid format").matches("#\\d{4}");

      // Defaults must never come back null, or downstream code NPEs.
      assertThat(u.getStats()).as("stats").isNotNull();
      assertThat(u.getFriends()).as("friends").isNotNull();
      assertThat(u.getFriendRequests()).as("friendRequests").isNotNull();
      assertThat(u.getMatchHistory()).as("matchHistory").isNotNull();

      // Mongoose's version key must round-trip, not vanish.
      assertThat(u.getVersion()).as("__v mapped for %s", u.getUsername()).isNotNull();
      assertThat(u.getCreatedAt()).as("createdAt").isNotNull();
    }
  }

  @Test
  @DisplayName("accounts without an explicit provider are treated as local")
  void missingProviderIsTreatedAsLocal() {
    // Two live users predate the `provider` field; both have a password and no
    // googleId, so they must authenticate as local accounts.
    List<UserDocument> legacy =
        userRepository.findAll().stream().filter(u -> u.getProvider() == null).toList();
    assumeThat(legacy).as("legacy users without provider").isNotEmpty();

    for (UserDocument u : legacy) {
      assertThat(u.isLocalAccount()).as("%s treated as local", u.getUsername()).isTrue();
      assertThat(u.getPassword()).as("%s has a password", u.getUsername()).isNotBlank();
      assertThat(u.getGoogleId()).as("%s has no googleId", u.getUsername()).isNull();
    }
  }

  @Test
  @DisplayName("existing password hashes are bcrypt and readable")
  void passwordHashesAreBcrypt() {
    List<UserDocument> withPassword =
        userRepository.findAll().stream().filter(u -> u.getPassword() != null).toList();
    assumeThat(withPassword).isNotEmpty();

    for (UserDocument u : withPassword) {
      // $2a$ is what bcryptjs produced; Spring's BCryptPasswordEncoder accepts
      // it, which is what makes existing logins keep working in Phase 2.
      assertThat(u.getPassword()).as("bcrypt hash for %s", u.getUsername()).startsWith("$2");
      assertThat(u.getPassword()).hasSize(60);
    }
  }

  @Test
  @DisplayName("subdocument _id and fields survive mapping")
  void subdocumentsMapCleanly() {
    List<UserDocument> withHistory =
        userRepository.findAll().stream().filter(u -> !u.getMatchHistory().isEmpty()).toList();
    assumeThat(withHistory).as("users with match history").isNotEmpty();

    for (UserDocument u : withHistory) {
      for (UserDocument.MatchHistoryEntry e : u.getMatchHistory()) {
        // Mongoose auto-generates _id per array element; losing it would make
        // updates regenerate ids and churn the document.
        assertThat(e.getId()).as("matchHistory _id").isNotNull();
        assertThat(e.getResult()).isIn("win", "loss");
        assertThat(e.getScore()).as("score like 3-1").matches("\\d+-\\d+");
        assertThat(e.getOpponentName()).isNotBlank();
        assertThat(e.getPlayedAt()).isNotNull();
      }
    }
  }

  @Test
  @DisplayName("the isOnline key maps (not 'online')")
  void isOnlineKeyIsCorrect() {
    // Guards the boolean-getter naming trap: if the property mapped to `online`
    // the stored key would be absent from raw documents.
    Document raw = mongoTemplate.getCollection("users").find().first();
    assumeThat(raw).isNotNull();
    assertThat(raw).as("raw user keys").containsKey("isOnline");
    assertThat(raw).doesNotContainKey("online");
  }

  @Test
  @DisplayName("production indexes still exist with expected options")
  void indexesMatchProduction() {
    // auto-index-creation is off, so these must already exist. If one is
    // missing, uniqueness or TTL eviction is silently not being enforced.
    assertIndex(UserDocument.class, "username_1", true, null);
    assertIndex(UserDocument.class, "email_1", true, null);
    assertIndex(UserDocument.class, "uid_1", true, null);
    assertIndex(UserDocument.class, "googleId_1", true, null);

    assertIndex(RoomDocument.class, "roomCode_1", true, null);
    assertIndex(RoomDocument.class, "createdAt_1", false, 3600.0);

    assertIndex(RefreshTokenDocument.class, "expiresAt_1", false, 0.0);
    assertIndex(RefreshTokenDocument.class, "token_1", false, null);
    assertIndex(RefreshTokenDocument.class, "user_1", false, null);
  }

  private void assertIndex(Class<?> type, String name, boolean unique, Double ttlSeconds) {
    IndexInfo info =
        mongoTemplate.indexOps(type).getIndexInfo().stream()
            .filter(i -> name.equals(i.getName()))
            .findFirst()
            .orElseThrow(
                () -> new AssertionError("Missing index '" + name + "' on " + type.getSimpleName()));

    assertThat(info.isUnique()).as("index %s unique", name).isEqualTo(unique);

    if (ttlSeconds == null) {
      assertThat(info.getExpireAfter()).as("index %s should not be TTL", name).isEmpty();
    } else {
      assertThat(info.getExpireAfter())
          .as("index %s TTL", name)
          .hasValueSatisfying(d -> assertThat(d.toSeconds()).isEqualTo(ttlSeconds.longValue()));
    }
  }
}
