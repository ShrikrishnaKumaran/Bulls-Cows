package com.bullscows.game.socket;

import com.bullscows.common.exception.ApiException;
import com.bullscows.game.engine.GameRules;
import com.bullscows.game.engine.RoundManager;
import com.bullscows.game.engine.TurnTimerService;
import com.bullscows.game.service.MatchHistoryService;
import com.bullscows.game.socket.dto.Ack;
import com.bullscows.game.state.GameState;
import com.bullscows.game.state.GameStateStore;
import com.corundumstudio.socketio.AckRequest;
import com.corundumstudio.socketio.SocketIOClient;
import com.corundumstudio.socketio.SocketIOServer;
import com.corundumstudio.socketio.annotation.OnEvent;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * In-game socket events, porting {@code sockets/gameHandler.js}.
 *
 * <p>Every state change runs through {@link GameStateStore#update}, which holds
 * the room lock for the whole read-modify-write. This is what replaces the
 * implicit atomicity Node got from its single-threaded event loop: without it,
 * two guesses arriving together could interleave and corrupt turn order,
 * the guess counter and scores.
 *
 * <p>Broadcasts happen <i>after</i> the locked section so a slow client cannot
 * hold the room lock.
 */
@Component
public class GameEventHandler {

  private static final Logger log = LoggerFactory.getLogger(GameEventHandler.class);

  private final GameStateStore gameStateStore;
  private final SocketUserService users;
  private final SocketEmitter emitter;
  private final TurnTimerService timers;
  private final MatchHistoryService matchHistory;

  public GameEventHandler(
      SocketIOServer server,
      GameStateStore gameStateStore,
      SocketUserService users,
      SocketEmitter emitter,
      TurnTimerService timers,
      MatchHistoryService matchHistory) {
    this.gameStateStore = gameStateStore;
    this.users = users;
    this.emitter = emitter;
    this.timers = timers;
    this.matchHistory = matchHistory;
    server.addListeners(this);
  }

  // ── game-init ───────────────────────────────────────────────────────────

  /** Returns the current state so a reloading client can resync. */
  @OnEvent("game-init")
  public void onGameInit(SocketIOClient client, Map<String, Object> data, AckRequest ack) {
    String userId = users.userId(client).orElse(null);
    if (userId == null) {
      sendAck(ack, Ack.error("Not authorized"));
      return;
    }

    String roomCode = normalize(stringValue(data, "roomCode"));
    Optional<GameState> found = gameStateStore.find(roomCode);
    if (found.isEmpty()) {
      sendAck(ack, Ack.error("Game not found"));
      return;
    }

    GameState game = found.get();
    if (!game.hasPlayer(userId)) {
      sendAck(ack, Ack.error("You are not part of this game"));
      return;
    }

    // Rejoin the socket room: after a reload this is a brand-new session.
    client.joinRoom(roomCode);

    Map<String, Object> state = new LinkedHashMap<>();
    state.put("status", game.getStatus());
    state.put("currentTurn", game.getCurrentTurn());
    state.put("logs", game.getLogs());
    state.put("format", game.getFormat());
    state.put("digits", game.getDigits());
    state.put("hostReady", game.getSecrets().containsKey(game.getHostId()));
    state.put("opponentReady", game.getSecrets().containsKey(game.getOpponentId()));
    state.put("roundNumber", game.getRoundNumber());
    state.put("scores", game.getScores());

    sendAck(ack, Ack.data("gameState", state));
  }

  // ── submit-secret ───────────────────────────────────────────────────────

  /**
   * Stores a player's secret; starts the round once both are in.
   *
   * <p>Secrets are never broadcast — the opponent is told only that one was
   * submitted.
   */
  @OnEvent("submit-secret")
  public void onSubmitSecret(SocketIOClient client, Map<String, Object> data, AckRequest ack) {
    String userId = users.userId(client).orElse(null);
    if (userId == null) {
      sendAck(ack, Ack.error("Not authorized"));
      return;
    }

    String roomCode = normalize(stringValue(data, "roomCode"));
    String secret = stringValue(data, "secret");

    // Outcome of the locked section, consumed for broadcasting below.
    record Outcome(String error, boolean bothReady, String opponentId, GameState game) {}

    Outcome outcome;
    try {
      Optional<GameState> updated =
          gameStateStore.update(
              roomCode,
              game -> {
                if (!game.hasPlayer(userId)) {
                  throw ApiException.badRequest("You are not part of this game");
                }
                GameRules.Validation validation =
                    GameRules.validateInput(secret, game.getDigits());
                if (!validation.isValid()) {
                  throw ApiException.badRequest(validation.error());
                }
                if (game.getSecrets().containsKey(userId)) {
                  throw ApiException.badRequest("You have already submitted your secret");
                }

                game.getSecrets().put(userId, secret);

                if (game.getSecrets().containsKey(game.getHostId())
                    && game.getSecrets().containsKey(game.getOpponentId())) {
                  game.setStatus(GameState.STATUS_PLAYING);
                  game.setCurrentTurn(RoundManager.determineFirstPlayer(game));
                }
              });

      if (updated.isEmpty()) {
        sendAck(ack, Ack.error("Game not found"));
        return;
      }

      GameState game = updated.get();
      outcome =
          new Outcome(
              null,
              GameState.STATUS_PLAYING.equals(game.getStatus()),
              game.otherPlayer(userId),
              game);
    } catch (ApiException e) {
      sendAck(ack, Ack.error(e.getMessage()));
      return;
    }

    sendAck(ack, Ack.successMessage("Secret submitted successfully"));

    // Tell the opponent someone is ready (targeted, as in the original).
    emitter.toUser(outcome.opponentId(), "opponent-ready", Map.of("oderId", userId));

    if (outcome.bothReady()) {
      GameState game = outcome.game();
      Map<String, Object> payload = new LinkedHashMap<>();
      payload.put("currentTurn", game.getCurrentTurn());
      payload.put("roundNumber", game.getRoundNumber());
      payload.put("timerDuration", game.isHardMode() ? TurnTimerService.TURN_SECONDS : null);
      emitter.toRoom(roomCode, "match-start", payload);

      startTurnTimer(roomCode);
    }
  }

  // ── submit-guess ────────────────────────────────────────────────────────

  /**
   * Scores a guess and advances the match.
   *
   * <p>The whole scoring/turn-flip/win-check sequence happens under the room
   * lock, so concurrent guesses are serialized rather than interleaved.
   */
  @OnEvent("submit-guess")
  public void onSubmitGuess(SocketIOClient client, Map<String, Object> data, AckRequest ack) {
    String userId = users.userId(client).orElse(null);
    if (userId == null) {
      sendAck(ack, Ack.error("Not authorized"));
      return;
    }

    String roomCode = normalize(stringValue(data, "roomCode"));
    String guess = stringValue(data, "guess");
    String playerName = users.username(client).orElse(null);

    /** What happened inside the lock, replayed as broadcasts afterwards. */
    record Outcome(
        GameState.GuessLog entry,
        String nextTurn,
        boolean roundWon,
        boolean matchWon,
        String opponentId,
        Map<String, Integer> finalScores,
        int roundNumber) {}

    Outcome outcome;
    try {
      final Outcome[] captured = new Outcome[1];

      Optional<GameState> updated =
          gameStateStore.update(
              roomCode,
              game -> {
                if (!GameState.STATUS_PLAYING.equals(game.getStatus())) {
                  throw ApiException.badRequest("Game is not in playing state");
                }
                if (!userId.equals(game.getCurrentTurn())) {
                  throw ApiException.badRequest("It is not your turn");
                }
                GameRules.Validation validation = GameRules.validateInput(guess, game.getDigits());
                if (!validation.isValid()) {
                  throw ApiException.badRequest(validation.error());
                }

                String opponentId = game.otherPlayer(userId);
                GameRules.Result result =
                    GameRules.calculate(game.getSecrets().get(opponentId), guess, game.getDigits());
                if (result.error() != null) {
                  throw ApiException.badRequest(result.error());
                }

                game.setGuessCounter(game.getGuessCounter() + 1);
                GameState.GuessLog entry = new GameState.GuessLog();
                entry.setPlayer(userId);
                entry.setPlayerName(playerName);
                entry.setGuess(guess);
                entry.setBulls(result.bulls());
                entry.setCows(result.cows());
                entry.setShit(result.shit());
                entry.setGuessNumber(game.getGuessCounter());
                entry.setTimestamp(Instant.now());
                game.getLogs().add(entry);

                // Turn always passes, win or not — the client renders the
                // result before any round-over transition.
                game.setCurrentTurn(opponentId);

                boolean roundWon = false;
                boolean matchWon = false;
                Map<String, Integer> finalScores = null;

                if (result.isWin()) {
                  RoundManager.updateScore(game, userId);
                  finalScores = RoundManager.buildFinalScores(game);

                  if (RoundManager.hasWonMatch(game, userId)) {
                    matchWon = true;
                    game.setStatus(GameState.STATUS_GAME_OVER);
                  } else {
                    roundWon = true;
                    // The loser of this round opens the next one.
                    RoundManager.resetForNextRound(game, opponentId);
                  }
                }

                captured[0] =
                    new Outcome(
                        entry,
                        game.getCurrentTurn(),
                        roundWon,
                        matchWon,
                        opponentId,
                        finalScores,
                        game.getRoundNumber());
              });

      if (updated.isEmpty()) {
        sendAck(ack, Ack.error("Game not found"));
        return;
      }
      outcome = captured[0];
    } catch (ApiException e) {
      sendAck(ack, Ack.error(e.getMessage()));
      return;
    }

    Map<String, Object> logPayload = logPayload(outcome.entry());
    sendAck(ack, Ack.data("result", logPayload));

    Map<String, Object> turnResult = new LinkedHashMap<>(logPayload);
    turnResult.put("nextTurn", outcome.nextTurn());
    emitter.toRoom(roomCode, "turn-result", turnResult);

    if (outcome.matchWon()) {
      timers.stop(roomCode);
      endMatch(roomCode, userId, outcome.opponentId(), outcome.finalScores(), playerName, null);
      return;
    }

    if (outcome.roundWon()) {
      timers.stop(roomCode);
      Map<String, Object> payload = new LinkedHashMap<>();
      payload.put("roundWinner", userId);
      payload.put("roundWinnerName", playerName);
      payload.put("roundLoser", outcome.opponentId());
      payload.put("scores", outcome.finalScores());
      payload.put("nextRound", outcome.roundNumber());
      emitter.toRoom(roomCode, "round-over", payload);
      return;
    }

    // Ordinary turn: restart the clock for the next player.
    startTurnTimer(roomCode);
  }

  // ── Timer ───────────────────────────────────────────────────────────────

  /** Starts the hard-mode countdown; a no-op in easy mode. */
  private void startTurnTimer(String roomCode) {
    GameState game = gameStateStore.find(roomCode).orElse(null);
    if (game == null || !game.isHardMode() || !GameState.STATUS_PLAYING.equals(game.getStatus())) {
      return;
    }

    timers.start(
        roomCode,
        remaining -> {
          gameStateStore.update(roomCode, s -> s.setTimerValue(remaining));
          emitter.toRoom(roomCode, "timer-tick", Map.of("timeLeft", remaining));
        },
        () -> onTurnTimeout(roomCode));
  }

  /** Skips the current player's turn when their clock runs out. */
  private void onTurnTimeout(String roomCode) {
    final String[] skipped = new String[2];

    Optional<GameState> updated =
        gameStateStore.update(
            roomCode,
            game -> {
              if (!GameState.STATUS_PLAYING.equals(game.getStatus())) {
                return;
              }
              String current = game.getCurrentTurn();
              String next = game.otherPlayer(current);
              game.setCurrentTurn(next);
              skipped[0] = current;
              skipped[1] = next;
            });

    if (updated.isEmpty() || skipped[0] == null) {
      return;
    }

    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("skippedPlayer", skipped[0]);
    payload.put("nextTurn", skipped[1]);
    payload.put("message", "Turn skipped due to timeout");
    emitter.toRoom(roomCode, "turn-skipped", payload);

    startTurnTimer(roomCode);
  }

  // ── Match end ───────────────────────────────────────────────────────────

  /**
   * Broadcasts {@code game-over} and records the result exactly once.
   *
   * <p>The {@code matchRecorded} flag is flipped inside the room lock, so the
   * concurrent end-game paths (win, quit, disconnect) cannot double-record —
   * the guard the original implemented with a plain object property.
   *
   * @param reason {@code null} for a normal win, otherwise the forfeit cause
   */
  public void endMatch(
      String roomCode,
      String winnerId,
      String loserId,
      Map<String, Integer> scores,
      String winnerName,
      String reason) {

    final boolean[] shouldRecord = {false};
    Optional<GameState> updated =
        gameStateStore.update(
            roomCode,
            game -> {
              if (!game.isMatchRecorded()) {
                game.setMatchRecorded(true);
                shouldRecord[0] = true;
              }
              game.setStatus(GameState.STATUS_GAME_OVER);
            });

    if (updated.isEmpty() || !shouldRecord[0]) {
      return;
    }
    GameState game = updated.get();

    Map<String, Integer> finalScores =
        scores != null ? scores : RoundManager.buildFinalScores(game);

    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("winner", winnerId);
    if (winnerName != null) {
      payload.put("winnerName", winnerName);
    }
    payload.put("finalScores", finalScores);
    payload.put("hostId", game.getHostId());
    payload.put("opponentId", game.getOpponentId());
    if (reason != null) {
      payload.put("reason", reason);
    }
    emitter.toRoom(roomCode, "game-over", payload);

    matchHistory.record(
        winnerId, loserId, finalScores, game.getFormat(), game.getDigits(), game.getDifficulty());

    log.debug("Match ended in room {}: winner={} reason={}", roomCode, winnerId, reason);
  }

  // ── Helpers ─────────────────────────────────────────────────────────────

  /** Serializes a log entry with the exact keys the client reads. */
  private static Map<String, Object> logPayload(GameState.GuessLog entry) {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("player", entry.getPlayer());
    payload.put("playerName", entry.getPlayerName());
    payload.put("guess", entry.getGuess());
    payload.put("bulls", entry.getBulls());
    payload.put("cows", entry.getCows());
    payload.put("shit", entry.getShit());
    payload.put("guessNumber", entry.getGuessNumber());
    payload.put("timestamp", entry.getTimestamp());
    return payload;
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
}
