package com.bullscows.game.engine;

import com.bullscows.game.state.GameState;
import java.security.SecureRandom;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Round and score bookkeeping, porting {@code sockets/roundManager.js}.
 *
 * <p>Pure functions over {@link GameState}; persistence is the caller's job, so
 * these run inside the room lock held by {@code GameStateStore.update}.
 */
public final class RoundManager {

  private static final SecureRandom RANDOM = new SecureRandom();

  private RoundManager() {}

  /** Increments a player's round wins and returns the new total. */
  public static int updateScore(GameState game, String userId) {
    int updated = game.getScores().getOrDefault(userId, 0) + 1;
    game.getScores().put(userId, updated);
    return updated;
  }

  /** Rounds needed to take the match: best-of-N requires ceil(N/2). */
  public static int winsNeeded(int format) {
    return (int) Math.ceil(format / 2.0);
  }

  public static boolean hasWonMatch(GameState game, String userId) {
    return game.getScores().getOrDefault(userId, 0) >= winsNeeded(game.getFormat());
  }

  /**
   * Resets per-round state for the next round.
   *
   * <p>Secrets, logs and the guess counter are cleared; scores and round number
   * carry over. The round loser is recorded so they open the next round.
   */
  public static void resetForNextRound(GameState game, String roundLoserId) {
    game.setRoundNumber(game.getRoundNumber() + 1);
    game.setStatus(GameState.STATUS_SETUP);
    game.getSecrets().clear();
    game.getLogs().clear();
    game.setGuessCounter(0);
    game.setRoundLoser(roundLoserId);
    game.setCurrentTurn(null);
    game.setTimerValue(null);
  }

  /** Scores keyed by player id, the shape the {@code game-over} payload uses. */
  public static Map<String, Integer> buildFinalScores(GameState game) {
    Map<String, Integer> scores = new LinkedHashMap<>();
    scores.put(game.getHostId(), game.getScores().getOrDefault(game.getHostId(), 0));
    scores.put(game.getOpponentId(), game.getScores().getOrDefault(game.getOpponentId(), 0));
    return scores;
  }

  /**
   * Chooses who opens a round: the previous round's loser, or a coin flip in
   * round one.
   *
   * <p>Clears {@code roundLoser} once consumed, matching the original's
   * {@code delete game.roundLoser}.
   */
  public static String determineFirstPlayer(GameState game) {
    String roundLoser = game.getRoundLoser();
    if (roundLoser != null) {
      game.setRoundLoser(null);
      return roundLoser;
    }
    return RANDOM.nextBoolean() ? game.getHostId() : game.getOpponentId();
  }
}
