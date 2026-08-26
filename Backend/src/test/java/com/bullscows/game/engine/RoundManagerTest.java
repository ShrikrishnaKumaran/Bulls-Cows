package com.bullscows.game.engine;

import static org.assertj.core.api.Assertions.assertThat;

import com.bullscows.game.state.GameState;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Unit tests for round/score bookkeeping, porting {@code roundManager.js}. */
class RoundManagerTest {

  private static final String HOST = "host-id";
  private static final String OPPONENT = "opponent-id";

  private GameState game(int format) {
    GameState state = new GameState();
    state.setRoomCode("TEST");
    state.setHost(new GameState.Player(HOST));
    state.setOpponent(new GameState.Player(OPPONENT));
    state.setFormat(format);
    state.setDigits(4);
    state.setDifficulty("easy");
    state.getScores().put(HOST, 0);
    state.getScores().put(OPPONENT, 0);
    return state;
  }

  @Test
  @DisplayName("best-of-N requires ceil(N/2) wins")
  void winsNeeded() {
    assertThat(RoundManager.winsNeeded(1)).isEqualTo(1);
    assertThat(RoundManager.winsNeeded(3)).isEqualTo(2);
    assertThat(RoundManager.winsNeeded(5)).isEqualTo(3);
  }

  @Test
  @DisplayName("a match is won only once the threshold is reached")
  void hasWonMatch() {
    GameState state = game(3);

    RoundManager.updateScore(state, HOST);
    assertThat(RoundManager.hasWonMatch(state, HOST)).as("1 of 2").isFalse();

    RoundManager.updateScore(state, HOST);
    assertThat(RoundManager.hasWonMatch(state, HOST)).as("2 of 2").isTrue();
    assertThat(RoundManager.hasWonMatch(state, OPPONENT)).isFalse();
  }

  @Test
  @DisplayName("best-of-1 ends after a single round")
  void singleRoundMatch() {
    GameState state = game(1);
    RoundManager.updateScore(state, OPPONENT);
    assertThat(RoundManager.hasWonMatch(state, OPPONENT)).isTrue();
  }

  @Test
  @DisplayName("resetting a round clears per-round state but keeps scores")
  void resetForNextRound() {
    GameState state = game(3);
    RoundManager.updateScore(state, HOST);
    state.setStatus(GameState.STATUS_PLAYING);
    state.getSecrets().put(HOST, "1234");
    state.getSecrets().put(OPPONENT, "5678");
    state.setGuessCounter(7);
    state.setCurrentTurn(HOST);
    state.setTimerValue(12);
    state.getLogs().add(new GameState.GuessLog());

    RoundManager.resetForNextRound(state, OPPONENT);

    assertThat(state.getRoundNumber()).isEqualTo(2);
    assertThat(state.getStatus()).isEqualTo(GameState.STATUS_SETUP);
    assertThat(state.getSecrets()).isEmpty();
    assertThat(state.getLogs()).isEmpty();
    assertThat(state.getGuessCounter()).isZero();
    assertThat(state.getCurrentTurn()).isNull();
    assertThat(state.getTimerValue()).isNull();
    // Scores must survive into the next round.
    assertThat(state.getScores()).containsEntry(HOST, 1);
    assertThat(state.getRoundLoser()).isEqualTo(OPPONENT);
  }

  @Test
  @DisplayName("the previous round's loser opens the next one, and is then cleared")
  void loserStartsNextRound() {
    GameState state = game(3);
    RoundManager.resetForNextRound(state, OPPONENT);

    assertThat(RoundManager.determineFirstPlayer(state)).isEqualTo(OPPONENT);
    // Consumed once, so the following round falls back to a random pick.
    assertThat(state.getRoundLoser()).isNull();
  }

  @Test
  @DisplayName("round one picks a starter at random from the two players")
  void firstRoundIsRandom() {
    GameState state = game(3);
    for (int i = 0; i < 50; i++) {
      assertThat(RoundManager.determineFirstPlayer(state)).isIn(HOST, OPPONENT);
    }
  }

  @Test
  @DisplayName("final scores include both players, defaulting to zero")
  void buildFinalScores() {
    GameState state = game(3);
    RoundManager.updateScore(state, HOST);
    RoundManager.updateScore(state, HOST);

    assertThat(RoundManager.buildFinalScores(state))
        .containsEntry(HOST, 2)
        .containsEntry(OPPONENT, 0)
        .hasSize(2);
  }

  @Test
  @DisplayName("updateScore returns the running total")
  void updateScoreReturnsTotal() {
    GameState state = game(5);
    assertThat(RoundManager.updateScore(state, HOST)).isEqualTo(1);
    assertThat(RoundManager.updateScore(state, HOST)).isEqualTo(2);
    assertThat(RoundManager.updateScore(state, OPPONENT)).isEqualTo(1);
  }
}
