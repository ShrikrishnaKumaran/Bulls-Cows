package com.bullscows.game.socket;

import com.bullscows.common.exception.ApiException;
import com.bullscows.game.service.ForfeitService;
import com.bullscows.game.socket.dto.Ack;
import com.bullscows.game.state.GameState;
import com.bullscows.game.state.GameStateStore;
import com.bullscows.game.state.PresenceStore;
import com.bullscows.room.RoomDocument;
import com.bullscows.room.RoomService;
import com.corundumstudio.socketio.AckRequest;
import com.corundumstudio.socketio.SocketIOClient;
import com.corundumstudio.socketio.SocketIOServer;
import com.corundumstudio.socketio.annotation.OnEvent;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.bson.types.ObjectId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Lobby socket events, porting {@code sockets/lobbyHandler.js}.
 *
 * <p>Event names, payload keys and acknowledgement shapes are reproduced
 * exactly — including the misspelled {@code oderId} — because the React stores
 * parse them directly.
 *
 * <p>Handlers that mutate live match state go through
 * {@link GameStateStore#update}, which applies the change under the room lock.
 *
 * <p>The forfeit-on-leave behavior is intentionally not implemented here: it
 * belongs with match recording in Phase 6. {@code leave-room} currently cleans
 * up the room and notifies the other player.
 */
@Component
public class LobbyEventHandler {

  private static final Logger log = LoggerFactory.getLogger(LobbyEventHandler.class);

  private final RoomService roomService;
  private final GameStateStore gameStateStore;
  private final PresenceStore presence;
  private final SocketUserService users;
  private final SocketEmitter emitter;
  private final ForfeitService forfeitService;

  public LobbyEventHandler(
      SocketIOServer server,
      RoomService roomService,
      GameStateStore gameStateStore,
      PresenceStore presence,
      SocketUserService users,
      SocketEmitter emitter,
      ForfeitService forfeitService) {
    this.roomService = roomService;
    this.gameStateStore = gameStateStore;
    this.presence = presence;
    this.users = users;
    this.emitter = emitter;
    this.forfeitService = forfeitService;
    server.addListeners(this);
  }

  // ── create-room ─────────────────────────────────────────────────────────

  /** Payload: {@code { format, digits, difficulty }}. */
  @OnEvent("create-room")
  public void onCreateRoom(SocketIOClient client, Map<String, Object> settings, AckRequest ack) {
    handle(
        client,
        ack,
        userId -> {
          RoomDocument room =
              roomService.createRoom(
                  new ObjectId(userId),
                  intValue(settings, "format"),
                  intValue(settings, "digits"),
                  stringValue(settings, "difficulty"));

          client.joinRoom(room.getRoomCode());
          return Ack.data("room", roomService.toPayload(room));
        });
  }

  // ── join-room ───────────────────────────────────────────────────────────

  /** Payload: the room code as a bare string. */
  @OnEvent("join-room")
  public void onJoinRoom(SocketIOClient client, String roomCode, AckRequest ack) {
    handle(
        client,
        ack,
        userId -> {
          RoomDocument room = roomService.joinRoom(roomCode, new ObjectId(userId));
          String code = room.getRoomCode();
          client.joinRoom(code);

          Map<String, Object> opponent = new LinkedHashMap<>();
          opponent.put("_id", userId);
          opponent.put("username", users.username(client).orElse(null));
          emitter.toRoomExcept(code, client, "player-joined", Map.of("opponent", opponent));

          // The host must click Start; joining alone does not begin the game.
          return Ack.data("room", roomService.toPayload(room));
        });
  }

  // ── start-game ──────────────────────────────────────────────────────────

  /** Host-only. Initializes live game state and notifies both players. */
  @OnEvent("start-game")
  public void onStartGame(SocketIOClient client, String roomCode, AckRequest ack) {
    handle(
        client,
        ack,
        userId -> {
          RoomDocument room = roomService.requireRoom(roomCode);

          if (!room.getHost().toHexString().equals(userId)) {
            throw ApiException.badRequest("Only the host can start the game");
          }
          if (room.getOpponent() == null) {
            throw ApiException.badRequest("Waiting for opponent to join");
          }

          String code = room.getRoomCode();
          String hostId = room.getHost().toHexString();
          String opponentId = room.getOpponent().toHexString();

          GameState state = new GameState();
          state.setRoomCode(code);
          state.setHost(new GameState.Player(hostId));
          state.setOpponent(new GameState.Player(opponentId));
          state.setFormat(room.getFormat());
          state.setDigits(room.getDigits());
          state.setDifficulty(room.getDifficulty());
          state.setStatus(GameState.STATUS_SETUP);
          state.getScores().put(hostId, 0);
          state.getScores().put(opponentId, 0);
          gameStateStore.save(state);

          // Make sure the opponent's sessions are in the socket room; they may
          // have joined from a different tab than the one that called join-room.
          emitter.joinUserToRoom(opponentId, code);
          emitter.joinUserToRoom(hostId, code);

          Map<String, Object> payload = roomService.toPayload(room);
          payload.put("roomId", room.getId().toHexString());
          emitter.toRoom(code, "game-start", payload);

          log.debug("Game started in room {} (host={}, opponent={})", code, hostId, opponentId);
          return Ack.success();
        });
  }

  // ── leave-room ──────────────────────────────────────────────────────────

  @OnEvent("leave-room")
  public void onLeaveRoom(SocketIOClient client, String roomCode, AckRequest ack) {
    handle(
        client,
        ack,
        userId -> {
          String code = normalize(roomCode);
          Optional<GameState> game = gameStateStore.find(code);
          boolean wasHost =
              game.map(g -> userId.equals(g.getHostId()))
                  .orElseGet(
                      () ->
                          roomService
                              .findRoom(roomCode)
                              .map(r -> r.getHost().toHexString().equals(userId))
                              .orElse(false));

          // Quitting a live match hands the win to the opponent. This emits
          // game-over and records the result before the room is torn down.
          forfeitService.forfeit(code, userId, ForfeitService.REASON_QUIT);

          roomService.leaveRoom(code, new ObjectId(userId));

          if (wasHost) {
            emitter.toRoomExcept(
                code,
                client,
                "room-closed",
                Map.of("reason", "host_left", "message", "Host has left the room"));
          } else {
            emitter.toRoomExcept(code, client, "player-left", Map.of("oderId", userId));
          }

          gameStateStore.delete(code);
          client.leaveRoom(code);
          return Ack.success();
        });
  }

  // ── get-room ────────────────────────────────────────────────────────────

  /** Also rejoins the socket room, which is what makes reconnection work. */
  @OnEvent("get-room")
  public void onGetRoom(SocketIOClient client, String roomCode, AckRequest ack) {
    handle(
        client,
        ack,
        userId -> {
          RoomDocument room = roomService.requireRoom(roomCode);
          client.joinRoom(room.getRoomCode());
          return Ack.data("room", roomService.toPayload(room));
        });
  }

  // ── room-message ────────────────────────────────────────────────────────

  /** Fire-and-forget chat relay; payload {@code { roomCode, message }}. */
  @OnEvent("room-message")
  public void onRoomMessage(SocketIOClient client, Map<String, Object> data, AckRequest ack) {
    users
        .userId(client)
        .ifPresent(
            userId -> {
              String roomCode = normalize(stringValue(data, "roomCode"));
              if (roomCode == null) {
                return;
              }
              Map<String, Object> sender = new LinkedHashMap<>();
              sender.put("_id", userId);
              sender.put("username", users.username(client).orElse(null));

              Map<String, Object> payload = new LinkedHashMap<>();
              payload.put("sender", sender);
              payload.put("message", stringValue(data, "message"));
              payload.put("timestamp", Instant.now());

              emitter.toRoom(roomCode, "room-message", payload);
            });
  }

  // ── player-ready ────────────────────────────────────────────────────────

  /** UI-only readiness ping; unrelated to secret submission. */
  @OnEvent("player-ready")
  public void onPlayerReady(SocketIOClient client, String roomCode, AckRequest ack) {
    users
        .userId(client)
        .ifPresent(
            userId ->
                emitter.toRoomExcept(
                    normalize(roomCode), client, "player-ready", Map.of("oderId", userId)));
  }

  // ── send-game-invite ────────────────────────────────────────────────────

  /** Payload: {@code { friendId, roomCode }}. Reaches all of the friend's devices. */
  @OnEvent("send-game-invite")
  public void onSendInvite(SocketIOClient client, Map<String, Object> data, AckRequest ack) {
    handle(
        client,
        ack,
        userId -> {
          String friendId = stringValue(data, "friendId");
          String roomCode = normalize(stringValue(data, "roomCode"));

          if (friendId == null || !presence.isOnline(friendId)) {
            throw ApiException.badRequest("Friend is offline");
          }
          RoomDocument room = roomService.requireRoom(roomCode);

          Map<String, Object> from = new LinkedHashMap<>();
          from.put("_id", userId);
          from.put("username", users.username(client).orElse(null));

          Map<String, Object> payload = new LinkedHashMap<>();
          payload.put("from", from);
          payload.put("roomCode", room.getRoomCode());
          payload.put("format", room.getFormat());
          payload.put("digits", room.getDigits());
          payload.put("difficulty", room.getDifficulty());
          payload.put("timestamp", Instant.now());

          emitter.toUser(friendId, "game-invite", payload);
          return Ack.successMessage("Invite sent");
        });
  }

  // ── decline-game-invite ─────────────────────────────────────────────────

  /** Payload: {@code { inviterId }}. */
  @OnEvent("decline-game-invite")
  public void onDeclineInvite(SocketIOClient client, Map<String, Object> data, AckRequest ack) {
    users
        .userId(client)
        .ifPresent(
            userId -> {
              String inviterId = stringValue(data, "inviterId");
              if (inviterId == null) {
                return;
              }
              Map<String, Object> by = new LinkedHashMap<>();
              by.put("_id", userId);
              by.put("username", users.username(client).orElse(null));
              emitter.toUser(inviterId, "invite-declined", Map.of("by", by));
            });
  }

  // ── Plumbing ────────────────────────────────────────────────────────────

  /** What a handler body produces: an ack payload, given the caller's id. */
  @FunctionalInterface
  private interface Action {
    Map<String, Object> run(String userId);
  }

  /**
   * Shared wrapper: resolves the caller, runs the action and always sends
   * exactly one acknowledgement.
   *
   * <p>The Node handlers wrapped every body in try/catch and replied
   * {@code { success: false, message }}. Reproducing that centrally matters
   * because a handler that throws without acking leaves the client's callback
   * pending forever — the UI would sit on a spinner rather than show an error.
   */
  private void handle(SocketIOClient client, AckRequest ack, Action action) {
    Optional<String> userId = users.userId(client);
    if (userId.isEmpty()) {
      sendAck(ack, Ack.error("Not authorized"));
      return;
    }
    try {
      sendAck(ack, action.run(userId.get()));
    } catch (ApiException e) {
      sendAck(ack, Ack.error(e.getMessage()));
    } catch (RuntimeException e) {
      log.error("Socket handler failed", e);
      sendAck(ack, Ack.error("Something went wrong. Please try again."));
    }
  }

  private void sendAck(AckRequest ack, Map<String, Object> payload) {
    if (ack != null && ack.isAckRequested()) {
      ack.sendAckData(payload);
    }
  }

  private static String normalize(String roomCode) {
    return roomCode == null ? null : roomCode.trim().toUpperCase(java.util.Locale.ROOT);
  }

  private static String stringValue(Map<String, Object> map, String key) {
    if (map == null) {
      return null;
    }
    Object value = map.get(key);
    return value == null ? null : String.valueOf(value);
  }

  private static Integer intValue(Map<String, Object> map, String key) {
    if (map == null) {
      return null;
    }
    Object value = map.get(key);
    if (value instanceof Number n) {
      return n.intValue();
    }
    if (value instanceof String s && !s.isBlank()) {
      try {
        return Integer.valueOf(s.trim());
      } catch (NumberFormatException e) {
        return null;
      }
    }
    return null;
  }
}
