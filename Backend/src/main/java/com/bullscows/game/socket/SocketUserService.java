package com.bullscows.game.socket;

import com.bullscows.user.UserDocument;
import com.bullscows.user.UserRepository;
import com.corundumstudio.socketio.SocketIOClient;
import java.util.List;
import java.util.Optional;
import org.bson.types.ObjectId;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

/**
 * Resolves the authenticated user for a socket session and maintains the
 * {@code isOnline} flag.
 *
 * <p>The handshake listener validates the JWT and records the user id on the
 * handshake; this reads it back so handlers get the same {@code socket.user}
 * the Node code relied on.
 */
@Service
public class SocketUserService {

  private final UserRepository userRepository;
  private final MongoTemplate mongoTemplate;

  public SocketUserService(UserRepository userRepository, MongoTemplate mongoTemplate) {
    this.userRepository = userRepository;
    this.mongoTemplate = mongoTemplate;
  }

  /** Session attribute holding the authenticated user id. */
  private static final String USER_ID_ATTRIBUTE = "bc.userId";

  /** Session attribute holding the username, cached for log payloads. */
  private static final String USERNAME_ATTRIBUTE = "bc.username";

  /**
   * Records the authenticated user on the session.
   *
   * <p>Called once at connect time so per-message handlers can identify the
   * caller without re-verifying the JWT or hitting Mongo.
   */
  public void bind(SocketIOClient client, UserDocument user) {
    client.set(USER_ID_ATTRIBUTE, user.getId().toHexString());
    client.set(USERNAME_ATTRIBUTE, user.getUsername());
  }

  /** @return the user id bound at connect time, if the session is authenticated. */
  public Optional<String> userId(SocketIOClient client) {
    String id = client.get(USER_ID_ATTRIBUTE);
    return (id == null || id.isBlank()) ? Optional.empty() : Optional.of(id);
  }

  /** @return the username bound at connect time. */
  public Optional<String> username(SocketIOClient client) {
    return Optional.ofNullable(client.get(USERNAME_ATTRIBUTE));
  }

  /** Loads the full user document. Prefer {@link #userId} on hot paths. */
  public Optional<UserDocument> findUser(SocketIOClient client) {
    return userId(client)
        .filter(ObjectId::isValid)
        .flatMap(id -> userRepository.findById(new ObjectId(id)));
  }

  /**
   * @throws IllegalStateException if the session has no valid user — which
   *     should be impossible, since the handshake listener rejects unauthorized
   *     connections before they reach a handler.
   */
  public UserDocument requireUser(SocketIOClient client) {
    return findUser(client)
        .orElseThrow(() -> new IllegalStateException("Socket session has no authenticated user"));
  }

  /**
   * Flips the online flag with a targeted {@code $set}.
   *
   * <p>A partial update rather than a full document save: saving the whole user
   * from a socket handler would race the REST layer and could clobber
   * concurrent changes to stats or friends.
   */
  public void setOnline(String userId, boolean online) {
    if (!ObjectId.isValid(userId)) {
      return;
    }
    mongoTemplate.updateFirst(
        Query.query(Criteria.where("_id").is(new ObjectId(userId))),
        Update.update("isOnline", online),
        UserDocument.class);
  }
}
