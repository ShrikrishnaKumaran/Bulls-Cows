package com.bullscows.game.service;

import com.bullscows.game.engine.TurnTimerService;
import com.bullscows.game.socket.GameEventHandler;
import com.bullscows.game.state.GameState;
import com.bullscows.game.state.GameStateStore;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Awards the win when a player abandons a live match.
 *
 * <p>Ports the forfeit branches of {@code leave-room} and {@code disconnect} in
 * the Node handlers. A match only forfeits while it is in {@code SETUP} or
 * {@code PLAYING}; leaving a finished game, or a lobby that never started, is
 * not a loss.
 *
 * <p>Recording is funnelled through {@link GameEventHandler#endMatch}, whose
 * {@code matchRecorded} guard runs inside the room lock — so a player who
 * quits and disconnects in quick succession still produces exactly one result.
 */
@Service
public class ForfeitService {

  private static final Logger log = LoggerFactory.getLogger(ForfeitService.class);

  /** Broadcast on the winner's side when an opponent quits deliberately. */
  public static final String REASON_QUIT = "opponent_quit";

  /** Broadcast when a connection drops. */
  public static final String REASON_DISCONNECT = "disconnect";

  private final GameStateStore gameStateStore;
  private final TurnTimerService timers;
  private final GameEventHandler gameEventHandler;

  public ForfeitService(
      GameStateStore gameStateStore,
      TurnTimerService timers,
      GameEventHandler gameEventHandler) {
    this.gameStateStore = gameStateStore;
    this.timers = timers;
    this.gameEventHandler = gameEventHandler;
  }

  /**
   * Forfeits a match on behalf of the leaving player, if one is in progress.
   *
   * @return true if a forfeit was applied
   */
  public boolean forfeit(String roomCode, String leavingUserId, String reason) {
    Optional<GameState> found = gameStateStore.find(roomCode);
    if (found.isEmpty()) {
      return false;
    }

    GameState game = found.get();
    if (!game.hasPlayer(leavingUserId)) {
      return false;
    }
    // Only a live match forfeits; a finished or not-yet-started one does not.
    if (!GameState.STATUS_SETUP.equals(game.getStatus())
        && !GameState.STATUS_PLAYING.equals(game.getStatus())) {
      return false;
    }
    if (game.isMatchRecorded()) {
      return false;
    }

    String winnerId = game.otherPlayer(leavingUserId);
    if (winnerId == null) {
      return false;
    }

    timers.stop(roomCode);

    log.debug("Forfeit in room {}: {} left ({}), {} wins", roomCode, leavingUserId, reason, winnerId);

    gameEventHandler.endMatch(
        roomCode,
        winnerId,
        leavingUserId,
        null, // current scores stand
        null, // winner name unknown here; the client already has both players
        reason);

    return true;
  }

  /** Finds the live match a user is in, if any. Used by the disconnect path. */
  public Optional<GameState> findActiveGameFor(String userId) {
    for (String roomCode : gameStateStore.activeRoomCodes()) {
      Optional<GameState> game = gameStateStore.find(roomCode);
      if (game.isPresent()
          && game.get().hasPlayer(userId)
          && !GameState.STATUS_GAME_OVER.equals(game.get().getStatus())) {
        return game;
      }
    }
    return Optional.empty();
  }
}
