package com.bullscows.room;

import com.bullscows.common.exception.ApiException;
import com.bullscows.user.UserDocument;
import com.bullscows.user.UserRepository;
import java.security.SecureRandom;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.bson.types.ObjectId;
import org.springframework.stereotype.Service;

/**
 * Room lifecycle, porting {@code services/roomService.js}.
 *
 * <p>Rooms are the persistent lobby record; live match state lives in Redis
 * (see {@code GameStateStore}). Both exist because a room must survive a page
 * reload before the game starts, while game state is per-match.
 *
 * <p>Deliberate fix: the Node {@code createRoom} recursed without a bound on
 * code collision. With 36^4 combinations that is unlikely to matter, but an
 * unbounded retry can stack overflow rather than failing cleanly, so attempts
 * are capped here.
 */
@Service
public class RoomService {

  private static final String CODE_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
  private static final int CODE_LENGTH = 4;
  private static final int MAX_CODE_ATTEMPTS = 20;

  private static final SecureRandom RANDOM = new SecureRandom();

  private final RoomRepository roomRepository;
  private final UserRepository userRepository;

  public RoomService(RoomRepository roomRepository, UserRepository userRepository) {
    this.roomRepository = roomRepository;
    this.userRepository = userRepository;
  }

  public RoomDocument createRoom(
      ObjectId hostId, Integer format, Integer digits, String difficulty) {
    RoomDocument room = new RoomDocument();
    room.setRoomCode(generateUniqueCode());
    room.setHost(hostId);
    room.setOpponent(null);
    room.setFormat(format == null ? 3 : format);
    room.setDigits(digits == null ? 4 : digits);
    room.setDifficulty(difficulty == null ? "easy" : difficulty);
    room.setStatus(RoomDocument.STATUS_WAITING);
    return roomRepository.save(room);
  }

  /**
   * Adds an opponent to a waiting room.
   *
   * <p>Error messages are the originals, since the client shows them verbatim.
   */
  public RoomDocument joinRoom(String roomCode, ObjectId playerId) {
    RoomDocument room = requireRoom(roomCode);

    // Check order is deliberate and matches roomService.js: a room that already
    // has an opponent must report "Room is full", not the generic status
    // message. Joining flips status to 'active', so a status-first check would
    // mask the full case for every third player.
    if (room.getOpponent() != null) {
      throw ApiException.badRequest("Room is full");
    }
    if (!RoomDocument.STATUS_WAITING.equals(room.getStatus())) {
      throw ApiException.badRequest("Room is not available");
    }
    if (room.getHost().equals(playerId)) {
      throw ApiException.badRequest("You cannot join your own room");
    }

    room.setOpponent(playerId);
    room.setStatus(RoomDocument.STATUS_ACTIVE);
    return roomRepository.save(room);
  }

  /**
   * Removes a player from a room.
   *
   * <p>Host leaving deletes the room outright; an opponent leaving reopens it.
   *
   * @return true if the room was deleted
   */
  public boolean leaveRoom(String roomCode, ObjectId playerId) {
    Optional<RoomDocument> found = roomRepository.findByRoomCode(roomCode);
    if (found.isEmpty()) {
      return false;
    }
    RoomDocument room = found.get();

    if (room.getHost().equals(playerId)) {
      roomRepository.delete(room);
      return true;
    }

    if (playerId.equals(room.getOpponent())) {
      room.setOpponent(null);
      room.setStatus(RoomDocument.STATUS_WAITING);
      roomRepository.save(room);
    }
    return false;
  }

  public RoomDocument requireRoom(String roomCode) {
    return roomRepository
        .findByRoomCode(normalize(roomCode))
        .orElseThrow(() -> ApiException.badRequest("Room not found"));
  }

  public Optional<RoomDocument> findRoom(String roomCode) {
    return roomRepository.findByRoomCode(normalize(roomCode));
  }

  /**
   * Serializes a room with its host/opponent expanded, replacing Mongoose's
   * {@code .populate('host', 'username _id')}.
   *
   * <p>The client reads {@code room.host.username} and {@code room.host._id},
   * so these must be nested objects rather than raw ids.
   */
  public Map<String, Object> toPayload(RoomDocument room) {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("_id", room.getId().toHexString());
    payload.put("roomCode", room.getRoomCode());
    payload.put("host", userSummary(room.getHost()));
    payload.put("opponent", userSummary(room.getOpponent()));
    payload.put("format", room.getFormat());
    payload.put("digits", room.getDigits());
    payload.put("difficulty", room.getDifficulty());
    payload.put("status", room.getStatus());
    return payload;
  }

  /** @return {@code { _id, username }} for a user id, or null if absent/deleted. */
  private Map<String, Object> userSummary(ObjectId userId) {
    if (userId == null) {
      return null;
    }
    Optional<UserDocument> user = userRepository.findById(userId);
    if (user.isEmpty()) {
      return null;
    }
    Map<String, Object> summary = new LinkedHashMap<>();
    summary.put("_id", user.get().getId().toHexString());
    summary.put("username", user.get().getUsername());
    return summary;
  }

  private String generateUniqueCode() {
    for (int attempt = 0; attempt < MAX_CODE_ATTEMPTS; attempt++) {
      StringBuilder code = new StringBuilder(CODE_LENGTH);
      for (int i = 0; i < CODE_LENGTH; i++) {
        code.append(CODE_ALPHABET.charAt(RANDOM.nextInt(CODE_ALPHABET.length())));
      }
      String candidate = code.toString();
      if (!roomRepository.existsByRoomCode(candidate)) {
        return candidate;
      }
    }
    throw new IllegalStateException("Could not generate a unique room code");
  }

  /** Room codes are stored uppercase; accept any casing from the client. */
  private static String normalize(String roomCode) {
    return roomCode == null ? null : roomCode.trim().toUpperCase(java.util.Locale.ROOT);
  }
}
