package com.bullscows.game.socket;

import com.bullscows.game.service.ForfeitService;
import com.bullscows.game.state.PresenceStore;
import com.bullscows.user.UserDocument;
import com.corundumstudio.socketio.SocketIOClient;
import com.corundumstudio.socketio.SocketIOServer;
import com.corundumstudio.socketio.annotation.OnConnect;
import com.corundumstudio.socketio.annotation.OnDisconnect;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Connect/disconnect lifecycle, porting the {@code io.on('connection')} and
 * {@code socket.on('disconnect')} blocks of {@code socketManager.js}.
 *
 * <p>Authentication happens here rather than in a netty-socketio
 * {@code AuthorizationListener}, because the client's {@code auth: { token }}
 * payload only arrives in the CONNECT packet — see
 * {@link SocketAuthorizationListener} for the detail. An unauthenticated client
 * is disconnected before any presence is recorded.
 *
 * <p>Presence is tracked per session so a user stays online while any tab is
 * open — the multi-device rule the Node {@code userSockets} map implemented.
 * Only the first session flips {@code isOnline} true in Mongo, and only the
 * last one flips it back.
 *
 * <p>Losing the last session while a match is live forfeits it to the opponent,
 * delegated to {@link ForfeitService}. Dropping one of several sessions does
 * not, which is why the forfeit check is gated on the offline transition.
 */
@Component
public class ConnectionHandler {

  private static final Logger log = LoggerFactory.getLogger(ConnectionHandler.class);

  private final PresenceStore presence;
  private final SocketUserService users;
  private final SocketAuthorizationListener authenticator;
  private final ForfeitService forfeitService;

  public ConnectionHandler(
      SocketIOServer server,
      PresenceStore presence,
      SocketUserService users,
      SocketAuthorizationListener authenticator,
      ForfeitService forfeitService) {
    this.presence = presence;
    this.users = users;
    this.authenticator = authenticator;
    this.forfeitService = forfeitService;
    server.addListeners(this);
  }

  @OnConnect
  public void onConnect(SocketIOClient client) {
    Optional<UserDocument> authenticated = authenticator.authenticate(client);

    if (authenticated.isEmpty()) {
      // No token echoed into logs — the Node version logged the raw JWT.
      log.debug("Rejecting unauthenticated socket session {}", client.getSessionId());
      client.disconnect();
      return;
    }

    UserDocument user = authenticated.get();
    String userId = user.getId().toHexString();
    String sessionId = client.getSessionId().toString();

    // Cache on the session so event handlers need not re-verify per message.
    users.bind(client, user);

    boolean cameOnline = presence.addSession(userId, sessionId);
    if (cameOnline) {
      users.setOnline(userId, true);
    }

    log.debug(
        "Socket connected: {} ({}), session {}, firstConnection={}",
        user.getUsername(),
        userId,
        sessionId,
        cameOnline);
  }

  @OnDisconnect
  public void onDisconnect(SocketIOClient client) {
    String sessionId = client.getSessionId().toString();

    // Resolve via the session→user mapping rather than the client attribute:
    // on an abrupt drop the attribute may already be gone.
    String userId = presence.userForSession(sessionId);
    if (userId == null) {
      return;
    }

    boolean wentOffline = presence.removeSession(userId, sessionId);
    if (wentOffline) {
      users.setOnline(userId, false);

      // Only forfeit once every session is gone. Closing one of several tabs
      // must not end a match — the same rule the Node handler applied by
      // checking whether the user still had sockets open.
      forfeitService
          .findActiveGameFor(userId)
          .ifPresent(
              game ->
                  forfeitService.forfeit(
                      game.getRoomCode(), userId, ForfeitService.REASON_DISCONNECT));
    }

    log.debug("Socket disconnected: session {}, wentOffline={}", sessionId, wentOffline);
  }
}
