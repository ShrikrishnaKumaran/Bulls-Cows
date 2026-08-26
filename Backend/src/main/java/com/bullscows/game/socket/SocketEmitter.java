package com.bullscows.game.socket;

import com.bullscows.game.state.PresenceStore;
import com.corundumstudio.socketio.SocketIOClient;
import com.corundumstudio.socketio.SocketIOServer;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Message fan-out helpers, replacing the emit utilities in
 * {@code socketManager.js}.
 *
 * <p>Covers the three targeting modes the Node handlers used:
 *
 * <ul>
 *   <li>{@code io.to(room).emit(...)} → {@link #toRoom} (everyone in the room)
 *   <li>{@code socket.to(room).emit(...)} → {@link #toRoomExcept} (all but sender)
 *   <li>{@code emitToUser(userId, ...)} → {@link #toUser} (every device of one user)
 * </ul>
 */
@Component
public class SocketEmitter {

  private final SocketIOServer server;
  private final PresenceStore presence;

  public SocketEmitter(SocketIOServer server, PresenceStore presence) {
    this.server = server;
    this.presence = presence;
  }

  /** Broadcasts to every client in a room, including the sender. */
  public void toRoom(String roomCode, String event, Object payload) {
    server.getRoomOperations(roomCode).sendEvent(event, payload);
  }

  /**
   * Broadcasts to a room excluding one client.
   *
   * <p>netty-socketio has no direct equivalent of {@code socket.to(...)}, so
   * the room is iterated and the sender skipped.
   */
  public void toRoomExcept(String roomCode, SocketIOClient sender, String event, Object payload) {
    UUID senderId = sender.getSessionId();
    for (SocketIOClient client : server.getRoomOperations(roomCode).getClients()) {
      if (!client.getSessionId().equals(senderId)) {
        client.sendEvent(event, payload);
      }
    }
  }

  /**
   * Sends to every session a user currently has open.
   *
   * <p>Used for notifications that should reach all of a user's tabs and
   * devices, such as a game invite.
   */
  public void toUser(String userId, String event, Object payload) {
    for (String sessionId : presence.sessionsOf(userId)) {
      SocketIOClient client = clientOf(sessionId);
      if (client != null) {
        client.sendEvent(event, payload);
      }
    }
  }

  /** Sends to one specific session. */
  public void toSession(String sessionId, String event, Object payload) {
    SocketIOClient client = clientOf(sessionId);
    if (client != null) {
      client.sendEvent(event, payload);
    }
  }

  /** Joins every session a user has to a room, so all their tabs stay in sync. */
  public void joinUserToRoom(String userId, String roomCode) {
    for (String sessionId : presence.sessionsOf(userId)) {
      SocketIOClient client = clientOf(sessionId);
      if (client != null) {
        client.joinRoom(roomCode);
      }
    }
  }

  private SocketIOClient clientOf(String sessionId) {
    try {
      return server.getClient(UUID.fromString(sessionId));
    } catch (IllegalArgumentException e) {
      // A malformed session id can only come from stale presence data.
      return null;
    }
  }
}
