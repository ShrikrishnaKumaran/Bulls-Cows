package com.bullscows.game.state;

import java.time.Duration;
import java.util.Set;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Tracks which socket sessions each user has open, replacing the Node
 * {@code userSockets} map ({@code Map<userId, Set<socketId>>}).
 *
 * <p>Multi-device semantics are preserved exactly: a user is online while they
 * hold at least one session, so closing one of several tabs must not mark them
 * offline. {@link #removeSession} therefore reports whether that was the user's
 * <i>last</i> session, which is the signal to flip {@code isOnline} in Mongo
 * and to treat a disconnect as a forfeit.
 *
 * <p>Sessions are stored as a Redis set per user with a TTL, so sessions
 * orphaned by an instance dying mid-connection cannot pin a user "online"
 * forever — a failure mode the in-memory version had on every crash, which the
 * Node server papered over by resetting everyone to offline at boot.
 */
@Component
public class PresenceStore {

  private static final String USER_KEY_PREFIX = "presence:user:";
  private static final String SESSION_KEY_PREFIX = "presence:session:";

  /** Refreshed on every add; well beyond any real connection lifetime. */
  private static final Duration TTL = Duration.ofHours(12);

  private final StringRedisTemplate redis;

  public PresenceStore(StringRedisTemplate redis) {
    this.redis = redis;
  }

  /**
   * Registers a session for a user.
   *
   * @return true if this is the user's first session, i.e. they just came online
   */
  public boolean addSession(String userId, String sessionId) {
    String userKey = userKey(userId);
    Long sizeAfter = redis.opsForSet().add(userKey, sessionId);
    redis.expire(userKey, TTL);

    // Reverse mapping so a disconnect can resolve its user without a scan.
    redis.opsForValue().set(sessionKey(sessionId), userId, TTL);

    Long total = redis.opsForSet().size(userKey);
    // First session iff the set now holds exactly one member and we added it.
    return sizeAfter != null && sizeAfter > 0 && total != null && total == 1L;
  }

  /**
   * Removes a session.
   *
   * @return true if the user has no sessions left, i.e. they just went offline
   */
  public boolean removeSession(String userId, String sessionId) {
    String userKey = userKey(userId);
    redis.opsForSet().remove(userKey, sessionId);
    redis.delete(sessionKey(sessionId));

    Long remaining = redis.opsForSet().size(userKey);
    if (remaining == null || remaining == 0L) {
      redis.delete(userKey);
      return true;
    }
    return false;
  }

  /** @return the user id that owns a session, or null if unknown. */
  public String userForSession(String sessionId) {
    return redis.opsForValue().get(sessionKey(sessionId));
  }

  /** All of a user's open sessions — used to fan a message out to every device. */
  public Set<String> sessionsOf(String userId) {
    Set<String> sessions = redis.opsForSet().members(userKey(userId));
    return sessions == null ? Set.of() : sessions;
  }

  public boolean isOnline(String userId) {
    Long size = redis.opsForSet().size(userKey(userId));
    return size != null && size > 0;
  }

  /**
   * Clears all presence data.
   *
   * <p>Mirrors {@code resetAllUsersOffline()} at Node startup. With shared
   * Redis this must only run when no other instance is serving traffic, since
   * it would otherwise evict live sessions belonging to healthy nodes.
   */
  public void clearAll() {
    Set<String> keys = redis.keys(USER_KEY_PREFIX + "*");
    if (keys != null && !keys.isEmpty()) {
      redis.delete(keys);
    }
    Set<String> sessions = redis.keys(SESSION_KEY_PREFIX + "*");
    if (sessions != null && !sessions.isEmpty()) {
      redis.delete(sessions);
    }
  }

  private static String userKey(String userId) {
    return USER_KEY_PREFIX + userId;
  }

  private static String sessionKey(String sessionId) {
    return SESSION_KEY_PREFIX + sessionId;
  }
}
