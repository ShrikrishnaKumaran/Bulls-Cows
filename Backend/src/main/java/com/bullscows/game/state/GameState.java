package com.bullscows.game.state;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Live state of one online match.
 *
 * <p>Port of the object literal built in {@code lobbyHandler.js} on
 * {@code start-game}. In Node this lived in a process-local {@code activeGames}
 * map; here it is serialized to Redis so it survives a restart and can be
 * shared across instances.
 *
 * <p>Field names are kept identical to the Node original — including the
 * misspelled <b>{@code oderId}</b> — because several of them are echoed
 * verbatim into socket payloads the React client reads. Renaming would be a
 * frontend-visible change.
 *
 * <p>A mutable POJO rather than a record: the game loop updates fields in place
 * under a per-room lock, mirroring how the handlers mutated the shared object.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class GameState {

  /** Waiting for both players to submit secrets. */
  public static final String STATUS_SETUP = "SETUP";

  /** Turns are being taken. */
  public static final String STATUS_PLAYING = "PLAYING";

  /** Match finished; kept briefly so late joiners can read the result. */
  public static final String STATUS_GAME_OVER = "GAME_OVER";

  private String roomCode;
  private Player host;
  private Player opponent;

  private Integer format;
  private Integer digits;
  private String difficulty;

  private String status = STATUS_SETUP;

  /** userId → secret. Never sent to the opposing client. */
  private Map<String, String> secrets = new HashMap<>();

  /** userId whose turn it is, null while in SETUP. */
  private String currentTurn;

  private List<GuessLog> logs = new ArrayList<>();

  /** Monotonic per-round counter used to order guesses in the UI. */
  private int guessCounter;

  private int roundNumber = 1;

  /** userId → rounds won. */
  private Map<String, Integer> scores = new HashMap<>();

  /**
   * Loser of the previous round, who starts the next one. Cleared once used.
   * Null in round 1, where the first player is chosen at random.
   */
  private String roundLoser;

  /** Guards against double-recording a result on concurrent end-game paths. */
  private boolean matchRecorded;

  /** Remaining seconds in hard mode; null in easy mode. */
  private Integer timerValue;

  /** A player in the match. */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public static class Player {
    /**
     * The user's MongoDB id. Named {@code oderId} to match the Node payloads
     * the client already parses — see class javadoc.
     */
    private String oderId;

    public Player() {}

    public Player(String oderId) {
      this.oderId = oderId;
    }

    public String getOderId() {
      return oderId;
    }

    public void setOderId(String oderId) {
      this.oderId = oderId;
    }
  }

  /** One guess and its result, broadcast as the {@code turn-result} payload. */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public static class GuessLog {
    private String player;
    private String playerName;
    private String guess;
    private int bulls;
    private int cows;
    /** Digits absent from the secret. Named as in the original payload. */
    private int shit;

    private int guessNumber;
    private Instant timestamp;

    public String getPlayer() {
      return player;
    }

    public void setPlayer(String player) {
      this.player = player;
    }

    public String getPlayerName() {
      return playerName;
    }

    public void setPlayerName(String playerName) {
      this.playerName = playerName;
    }

    public String getGuess() {
      return guess;
    }

    public void setGuess(String guess) {
      this.guess = guess;
    }

    public int getBulls() {
      return bulls;
    }

    public void setBulls(int bulls) {
      this.bulls = bulls;
    }

    public int getCows() {
      return cows;
    }

    public void setCows(int cows) {
      this.cows = cows;
    }

    public int getShit() {
      return shit;
    }

    public void setShit(int shit) {
      this.shit = shit;
    }

    public int getGuessNumber() {
      return guessNumber;
    }

    public void setGuessNumber(int guessNumber) {
      this.guessNumber = guessNumber;
    }

    public Instant getTimestamp() {
      return timestamp;
    }

    public void setTimestamp(Instant timestamp) {
      this.timestamp = timestamp;
    }
  }

  // ── Convenience accessors used by the engine ────────────────────────────

  @JsonIgnore
  public String getHostId() {
    return host == null ? null : host.getOderId();
  }

  @JsonIgnore
  public String getOpponentId() {
    return opponent == null ? null : opponent.getOderId();
  }

  /** @return the other player's id, or null if the given id is not in this game. */
  @JsonIgnore
  public String otherPlayer(String userId) {
    if (userId == null) {
      return null;
    }
    if (userId.equals(getHostId())) {
      return getOpponentId();
    }
    if (userId.equals(getOpponentId())) {
      return getHostId();
    }
    return null;
  }

  @JsonIgnore
  public boolean hasPlayer(String userId) {
    return userId != null && (userId.equals(getHostId()) || userId.equals(getOpponentId()));
  }

  @JsonIgnore
  public boolean isHardMode() {
    return "hard".equals(difficulty);
  }

  // ── Accessors ───────────────────────────────────────────────────────────

  public String getRoomCode() {
    return roomCode;
  }

  public void setRoomCode(String roomCode) {
    this.roomCode = roomCode;
  }

  public Player getHost() {
    return host;
  }

  public void setHost(Player host) {
    this.host = host;
  }

  public Player getOpponent() {
    return opponent;
  }

  public void setOpponent(Player opponent) {
    this.opponent = opponent;
  }

  public Integer getFormat() {
    return format;
  }

  public void setFormat(Integer format) {
    this.format = format;
  }

  public Integer getDigits() {
    return digits;
  }

  public void setDigits(Integer digits) {
    this.digits = digits;
  }

  public String getDifficulty() {
    return difficulty;
  }

  public void setDifficulty(String difficulty) {
    this.difficulty = difficulty;
  }

  public String getStatus() {
    return status;
  }

  public void setStatus(String status) {
    this.status = status;
  }

  public Map<String, String> getSecrets() {
    return secrets;
  }

  public void setSecrets(Map<String, String> secrets) {
    this.secrets = secrets;
  }

  public String getCurrentTurn() {
    return currentTurn;
  }

  public void setCurrentTurn(String currentTurn) {
    this.currentTurn = currentTurn;
  }

  public List<GuessLog> getLogs() {
    return logs;
  }

  public void setLogs(List<GuessLog> logs) {
    this.logs = logs;
  }

  public int getGuessCounter() {
    return guessCounter;
  }

  public void setGuessCounter(int guessCounter) {
    this.guessCounter = guessCounter;
  }

  public int getRoundNumber() {
    return roundNumber;
  }

  public void setRoundNumber(int roundNumber) {
    this.roundNumber = roundNumber;
  }

  public Map<String, Integer> getScores() {
    return scores;
  }

  public void setScores(Map<String, Integer> scores) {
    this.scores = scores;
  }

  public String getRoundLoser() {
    return roundLoser;
  }

  public void setRoundLoser(String roundLoser) {
    this.roundLoser = roundLoser;
  }

  public boolean isMatchRecorded() {
    return matchRecorded;
  }

  public void setMatchRecorded(boolean matchRecorded) {
    this.matchRecorded = matchRecorded;
  }

  public Integer getTimerValue() {
    return timerValue;
  }

  public void setTimerValue(Integer timerValue) {
    this.timerValue = timerValue;
  }
}
