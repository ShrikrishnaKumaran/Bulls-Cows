package com.bullscows.game.state;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * Integration tests for the Redis-backed game state (plan Phase 4).
 *
 * <p>Runs against a real Redis ({@code docker compose up -d}) rather than a
 * mock, because the properties under test — atomic set-if-absent, TTL, Lua
 * compare-and-delete, concurrent read-modify-write — are exactly the ones a
 * mock would fake away.
 *
 * <p>Every key created here is namespaced with a unique room code and deleted
 * afterwards.
 */
@SpringBootTest
@ActiveProfiles("dev")
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "MONGO_URI", matches = ".+")
class GameStateStoreTest {

  @Autowired private GameStateStore store;
  @Autowired private RoomLock roomLock;
  @Autowired private StringRedisTemplate redis;

  private final List<String> rooms = new ArrayList<>();

  @AfterEach
  void cleanup() {
    rooms.forEach(store::delete);
    rooms.clear();
  }

  private String newRoom() {
    String code = "T" + (System.nanoTime() % 100000);
    rooms.add(code);
    return code;
  }

  private GameState game(String roomCode) {
    GameState state = new GameState();
    state.setRoomCode(roomCode);
    state.setHost(new GameState.Player("host-user-id"));
    state.setOpponent(new GameState.Player("opp-user-id"));
    state.setFormat(3);
    state.setDigits(4);
    state.setDifficulty("hard");
    state.getScores().put("host-user-id", 0);
    state.getScores().put("opp-user-id", 0);
    return state;
  }

  @Test
  @DisplayName("state round-trips through Redis with every field intact")
  void roundTripsCleanly() {
    String room = newRoom();
    GameState original = game(room);
    original.setStatus(GameState.STATUS_PLAYING);
    original.setCurrentTurn("host-user-id");
    original.getSecrets().put("host-user-id", "1234");
    original.setRoundNumber(2);
    original.setRoundLoser("opp-user-id");
    original.setTimerValue(27);
    original.setMatchRecorded(true);

    GameState.GuessLog entry = new GameState.GuessLog();
    entry.setPlayer("host-user-id");
    entry.setPlayerName("Alice");
    entry.setGuess("5678");
    entry.setBulls(1);
    entry.setCows(2);
    entry.setShit(1);
    entry.setGuessNumber(1);
    entry.setTimestamp(Instant.now());
    original.getLogs().add(entry);

    store.save(original);
    GameState loaded = store.find(room).orElseThrow();

    assertThat(loaded.getRoomCode()).isEqualTo(room);
    assertThat(loaded.getHostId()).isEqualTo("host-user-id");
    assertThat(loaded.getOpponentId()).isEqualTo("opp-user-id");
    assertThat(loaded.getStatus()).isEqualTo(GameState.STATUS_PLAYING);
    assertThat(loaded.getCurrentTurn()).isEqualTo("host-user-id");
    assertThat(loaded.getSecrets()).containsEntry("host-user-id", "1234");
    assertThat(loaded.getRoundNumber()).isEqualTo(2);
    assertThat(loaded.getRoundLoser()).isEqualTo("opp-user-id");
    assertThat(loaded.getTimerValue()).isEqualTo(27);
    assertThat(loaded.isMatchRecorded()).isTrue();
    assertThat(loaded.isHardMode()).isTrue();

    assertThat(loaded.getLogs()).hasSize(1);
    GameState.GuessLog log = loaded.getLogs().get(0);
    assertThat(log.getGuess()).isEqualTo("5678");
    assertThat(log.getBulls()).isEqualTo(1);
    assertThat(log.getCows()).isEqualTo(2);
    assertThat(log.getShit()).isEqualTo(1);
    assertThat(log.getPlayerName()).isEqualTo("Alice");
    assertThat(log.getTimestamp()).isNotNull();
  }

  @Test
  @DisplayName("the stored JSON keeps the field name 'oderId' the client expects")
  void preservesOderIdSpelling() {
    String room = newRoom();
    store.save(game(room));

    String raw = redis.opsForValue().get("game:" + room);

    // The misspelling is echoed into socket payloads; renaming it would be a
    // frontend-visible change.
    assertThat(raw).contains("oderId");
    assertThat(raw).doesNotContain("userId");
  }

  @Test
  @DisplayName("missing and deleted games read back as empty")
  void missingGameIsEmpty() {
    String room = newRoom();
    assertThat(store.find(room)).isEmpty();
    assertThat(store.exists(room)).isFalse();

    store.save(game(room));
    assertThat(store.exists(room)).isTrue();

    store.delete(room);
    assertThat(store.find(room)).isEmpty();
  }

  @Test
  @DisplayName("corrupt JSON is discarded rather than wedging the room")
  void corruptStateIsDiscarded() {
    String room = newRoom();
    redis.opsForValue().set("game:" + room, "{not valid json");

    assertThat(store.find(room)).isEmpty();
    // And the bad value is cleared, so the room is usable again.
    assertThat(redis.hasKey("game:" + room)).isFalse();
  }

  @Test
  @DisplayName("update applies a mutation atomically and persists it")
  void updatePersistsMutation() {
    String room = newRoom();
    store.save(game(room));

    store.update(room, s -> s.setStatus(GameState.STATUS_PLAYING));

    assertThat(store.find(room).orElseThrow().getStatus())
        .isEqualTo(GameState.STATUS_PLAYING);
  }

  @Test
  @DisplayName("update on a missing game is a no-op")
  void updateMissingGame() {
    AtomicInteger called = new AtomicInteger();

    assertThat(store.update(newRoom(), s -> called.incrementAndGet())).isEmpty();
    assertThat(called).hasValue(0);
  }

  /**
   * The reason {@link RoomLock} exists.
   *
   * <p>Twenty threads each increment the guess counter. Without locking these
   * read-modify-write cycles interleave and the final value comes out below 20
   * — the same corruption that would scramble turn order and scores in a real
   * match.
   */
  @Test
  @DisplayName("concurrent updates do not lose writes")
  void concurrentUpdatesAreSerialized() throws Exception {
    String room = newRoom();
    store.save(game(room));

    int threads = 20;
    ExecutorService pool = Executors.newFixedThreadPool(threads);
    CountDownLatch start = new CountDownLatch(1);
    CountDownLatch done = new CountDownLatch(threads);

    for (int i = 0; i < threads; i++) {
      pool.submit(
          () -> {
            try {
              start.await();
              store.update(room, s -> s.setGuessCounter(s.getGuessCounter() + 1));
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
            } finally {
              done.countDown();
            }
          });
    }

    start.countDown();
    assertThat(done.await(60, TimeUnit.SECONDS)).as("all updates finished").isTrue();
    pool.shutdown();

    assertThat(store.find(room).orElseThrow().getGuessCounter())
        .as("every increment must survive")
        .isEqualTo(threads);
  }

  @Test
  @DisplayName("the room lock serializes critical sections")
  void lockProvidesMutualExclusion() throws Exception {
    String room = newRoom();
    AtomicInteger concurrent = new AtomicInteger();
    AtomicInteger maxObserved = new AtomicInteger();

    int threads = 8;
    ExecutorService pool = Executors.newFixedThreadPool(threads);
    CountDownLatch done = new CountDownLatch(threads);

    for (int i = 0; i < threads; i++) {
      pool.submit(
          () -> {
            try {
              roomLock.withLock(
                  room,
                  () -> {
                    int now = concurrent.incrementAndGet();
                    maxObserved.accumulateAndGet(now, Math::max);
                    try {
                      Thread.sleep(20);
                    } catch (InterruptedException e) {
                      Thread.currentThread().interrupt();
                    }
                    concurrent.decrementAndGet();
                  });
            } finally {
              done.countDown();
            }
          });
    }

    assertThat(done.await(60, TimeUnit.SECONDS)).isTrue();
    pool.shutdown();

    assertThat(maxObserved.get()).as("never more than one holder at a time").isEqualTo(1);
  }

  @Test
  @DisplayName("a lock is released even when the action throws")
  void lockReleasedOnException() {
    String room = newRoom();

    org.assertj.core.api.Assertions.assertThatThrownBy(
            () ->
                roomLock.withLock(
                    room,
                    () -> {
                      throw new IllegalStateException("boom");
                    }))
        .isInstanceOf(IllegalStateException.class);

    // If the lock leaked, this second acquisition would block until the lease
    // expired and then fail.
    assertThat(roomLock.withLock(room, () -> "acquired")).isEqualTo("acquired");
  }

  @Test
  @DisplayName("otherPlayer and hasPlayer resolve both sides")
  void playerHelpers() {
    GameState state = game(newRoom());

    assertThat(state.otherPlayer("host-user-id")).isEqualTo("opp-user-id");
    assertThat(state.otherPlayer("opp-user-id")).isEqualTo("host-user-id");
    assertThat(state.otherPlayer("stranger")).isNull();
    assertThat(state.otherPlayer(null)).isNull();

    assertThat(state.hasPlayer("host-user-id")).isTrue();
    assertThat(state.hasPlayer("stranger")).isFalse();
  }

  @Test
  @DisplayName("saved games carry a TTL so abandoned rooms expire")
  void stateHasTtl() {
    String room = newRoom();
    store.save(game(room));

    Long ttl = redis.getExpire("game:" + room);
    assertThat(ttl).as("TTL is set").isNotNull().isGreaterThan(0);
  }
}
