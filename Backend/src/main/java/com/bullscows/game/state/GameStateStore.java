package com.bullscows.game.state;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Stores live match state, replacing the Node {@code activeGames} object.
 *
 * <p>Each game is one JSON string at {@code game:{roomCode}}. Keys carry a TTL
 * so abandoned matches cannot accumulate — the Node version leaked any game
 * whose players vanished without a clean end, since only the explicit
 * end-of-game paths called {@code delete activeGames[roomCode]}.
 *
 * <p>Mutations should go through {@link #update} so the read-modify-write runs
 * under the room lock. Calling {@link #save} directly is safe only when the
 * caller already holds the lock.
 */
@Component
public class GameStateStore {

  private static final Logger log = LoggerFactory.getLogger(GameStateStore.class);

  private static final String KEY_PREFIX = "game:";

  /**
   * Games outlive any realistic match but not a forgotten room. The Node
   * cleanup path deleted a finished game after 60s; this is the backstop for
   * everything that never reaches that path.
   */
  private static final Duration TTL = Duration.ofHours(6);

  private final StringRedisTemplate redis;
  private final ObjectMapper mapper;
  private final RoomLock roomLock;

  public GameStateStore(
      StringRedisTemplate redis,
      @Qualifier("redisObjectMapper") ObjectMapper mapper,
      RoomLock roomLock) {
    this.redis = redis;
    this.mapper = mapper;
    this.roomLock = roomLock;
  }

  public Optional<GameState> find(String roomCode) {
    String json = redis.opsForValue().get(key(roomCode));
    if (json == null) {
      return Optional.empty();
    }
    try {
      return Optional.of(mapper.readValue(json, GameState.class));
    } catch (JsonProcessingException e) {
      // A value we cannot parse is unusable; drop it rather than wedging the
      // room on every subsequent read.
      log.error("Corrupt game state for {}, discarding: {}", roomCode, e.getMessage());
      delete(roomCode);
      return Optional.empty();
    }
  }

  /** Writes state and refreshes the TTL. Caller must hold the room lock. */
  public void save(GameState state) {
    try {
      redis.opsForValue().set(key(state.getRoomCode()), mapper.writeValueAsString(state), TTL);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Failed to serialize game state", e);
    }
  }

  /**
   * Atomically reads, mutates and writes back a game.
   *
   * <p>This is the safe way to change state: the whole read-modify-write runs
   * inside the room lock, so two concurrent guesses cannot interleave.
   *
   * @return the updated state, or empty if no such game exists
   */
  public Optional<GameState> update(String roomCode, Consumer<GameState> mutation) {
    return roomLock.withLock(
        roomCode,
        () -> {
          Optional<GameState> found = find(roomCode);
          found.ifPresent(
              state -> {
                mutation.accept(state);
                save(state);
              });
          return found;
        });
  }

  public void delete(String roomCode) {
    redis.delete(key(roomCode));
  }

  public boolean exists(String roomCode) {
    return Boolean.TRUE.equals(redis.hasKey(key(roomCode)));
  }

  /** Room codes with live state. Intended for diagnostics, not hot paths. */
  public Set<String> activeRoomCodes() {
    Set<String> keys = redis.keys(KEY_PREFIX + "*");
    return keys == null
        ? Set.of()
        : keys.stream().map(k -> k.substring(KEY_PREFIX.length())).collect(java.util.stream.Collectors.toSet());
  }

  private static String key(String roomCode) {
    return KEY_PREFIX + roomCode;
  }
}
