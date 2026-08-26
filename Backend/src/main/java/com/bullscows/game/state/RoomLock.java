package com.bullscows.game.state;

import java.time.Duration;
import java.util.Collections;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * Per-room mutual exclusion, backed by Redis.
 *
 * <p>This exists to close a correctness gap the port introduces. Node's event
 * loop is single-threaded, so a handler like {@code submit-guess} ran to
 * completion before the next event was processed — read-modify-write on the
 * shared game object was implicitly atomic. On the JVM two guesses can be
 * handled concurrently on different threads (and, with Redis-backed state,
 * different instances), which would interleave turn changes, the guess counter
 * and scores.
 *
 * <p>Implementation notes:
 *
 * <ul>
 *   <li>Acquire is {@code SET key token NX PX ttl} — atomic, with a TTL so a
 *       crashed holder cannot deadlock the room forever.
 *   <li>Release is a Lua compare-and-delete, so a caller whose lease already
 *       expired cannot delete a lock another thread now owns.
 *   <li>Acquisition retries briefly rather than failing fast: contention here
 *       is short-lived (a Redis round-trip or two), and rejecting a legitimate
 *       guess would be worse than waiting a few milliseconds.
 * </ul>
 */
@Component
public class RoomLock {

  private static final Logger log = LoggerFactory.getLogger(RoomLock.class);

  private static final String KEY_PREFIX = "lock:room:";

  /** Long enough to cover a handler doing Mongo writes, short enough to self-heal. */
  private static final Duration LEASE = Duration.ofSeconds(10);

  private static final Duration MAX_WAIT = Duration.ofSeconds(5);
  private static final long RETRY_SLEEP_MS = 25;

  /** Deletes the key only if it still holds our token. */
  private static final DefaultRedisScript<Long> RELEASE_SCRIPT =
      new DefaultRedisScript<>(
          "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1])"
              + " else return 0 end",
          Long.class);

  private final StringRedisTemplate redis;

  public RoomLock(StringRedisTemplate redis) {
    this.redis = redis;
  }

  /** Runs {@code action} while holding the room's lock. */
  public <T> T withLock(String roomCode, Supplier<T> action) {
    String key = KEY_PREFIX + roomCode;
    String token = UUID.randomUUID().toString();

    if (!acquire(key, token)) {
      throw new IllegalStateException("Timed out acquiring lock for room " + roomCode);
    }
    try {
      return action.get();
    } finally {
      release(key, token);
    }
  }

  /** Void-returning convenience overload. */
  public void withLock(String roomCode, Runnable action) {
    withLock(
        roomCode,
        () -> {
          action.run();
          return null;
        });
  }

  private boolean acquire(String key, String token) {
    long deadline = System.nanoTime() + MAX_WAIT.toNanos();
    while (System.nanoTime() < deadline) {
      Boolean acquired = redis.opsForValue().setIfAbsent(key, token, LEASE);
      if (Boolean.TRUE.equals(acquired)) {
        return true;
      }
      try {
        Thread.sleep(RETRY_SLEEP_MS);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        return false;
      }
    }
    return false;
  }

  private void release(String key, String token) {
    try {
      redis.execute(RELEASE_SCRIPT, Collections.singletonList(key), token);
    } catch (RuntimeException e) {
      // The lease expires on its own, so a failed release is recoverable.
      log.warn("Failed to release lock {}: {}", key, e.getMessage());
    }
  }
}
