package com.bullscows.game.service;

import com.bullscows.user.UserDocument;
import com.bullscows.user.UserRepository;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import org.bson.types.ObjectId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

/**
 * Persists match results, porting {@code recordMatchResult} in
 * {@code sockets/gameHandler.js}.
 *
 * <p>Updates are expressed as MongoDB operators rather than read-modify-write
 * saves, which matters for two reasons:
 *
 * <ul>
 *   <li>{@code $inc} on stats is atomic, so the winner's and loser's updates
 *       cannot clobber each other or a concurrent REST write.
 *   <li>{@code $push} with {@code $position: 0, $slice: 50} keeps history
 *       newest-first and capped at 50 entries. Saving the whole document
 *       instead would silently drop the cap and could lose a concurrent
 *       change elsewhere in the user record.
 * </ul>
 */
@Service
public class MatchHistoryService {

  private static final Logger log = LoggerFactory.getLogger(MatchHistoryService.class);

  /** Matches the {@code $slice: 50} in the original. */
  private static final int HISTORY_LIMIT = 50;

  private final MongoTemplate mongoTemplate;
  private final UserRepository userRepository;

  public MatchHistoryService(MongoTemplate mongoTemplate, UserRepository userRepository) {
    this.mongoTemplate = mongoTemplate;
    this.userRepository = userRepository;
  }

  /**
   * Records a finished match for both players.
   *
   * <p>Callers must ensure this runs once per match — the original guarded with
   * a {@code matchRecorded} flag on the game object, since several code paths
   * (win, forfeit, disconnect) can end a match.
   *
   * @param scores final scores keyed by player id
   */
  public void record(
      String winnerId,
      String loserId,
      Map<String, Integer> scores,
      Integer format,
      Integer digits,
      String difficulty) {

    if (winnerId == null || loserId == null || winnerId.equals(loserId)) {
      log.error("Refusing to record match with winner={} loser={}", winnerId, loserId);
      return;
    }
    if (!ObjectId.isValid(winnerId) || !ObjectId.isValid(loserId)) {
      log.error("Refusing to record match with malformed ids");
      return;
    }

    Optional<UserDocument> winner = userRepository.findById(new ObjectId(winnerId));
    Optional<UserDocument> loser = userRepository.findById(new ObjectId(loserId));
    if (winner.isEmpty() || loser.isEmpty()) {
      log.error("Cannot record match: winner or loser no longer exists");
      return;
    }

    int winnerScore = scores == null ? 0 : scores.getOrDefault(winnerId, 0);
    int loserScore = scores == null ? 0 : scores.getOrDefault(loserId, 0);
    Instant playedAt = Instant.now();

    applyResult(
        winner.get(),
        loser.get(),
        "win",
        winnerScore + "-" + loserScore,
        format,
        digits,
        difficulty,
        playedAt);

    applyResult(
        loser.get(),
        winner.get(),
        "loss",
        loserScore + "-" + winnerScore,
        format,
        digits,
        difficulty,
        playedAt);

    log.info(
        "Recorded match: {} beat {} {}-{} (Bo{})",
        winner.get().getUsername(),
        loser.get().getUsername(),
        winnerScore,
        loserScore,
        format);
  }

  /** Applies one side of the result with atomic operators. */
  private void applyResult(
      UserDocument player,
      UserDocument opponent,
      String result,
      String score,
      Integer format,
      Integer digits,
      String difficulty,
      Instant playedAt) {

    UserDocument.MatchHistoryEntry entry = new UserDocument.MatchHistoryEntry();
    // Mongoose generated an _id for each array element; the client uses it as a
    // React list key, so one is created here too.
    entry.setId(new ObjectId());
    entry.setOpponent(opponent.getId());
    entry.setOpponentName(opponent.getUsername());
    entry.setResult(result);
    entry.setScore(score);
    entry.setFormat(format);
    entry.setDigits(digits);
    entry.setDifficulty(difficulty);
    entry.setPlayedAt(playedAt);

    Update update =
        new Update()
            .inc("stats.totalGames", 1)
            .inc("win".equals(result) ? "stats.wins" : "stats.losses", 1);

    update.push("matchHistory").atPosition(0).slice(HISTORY_LIMIT).value(entry);

    mongoTemplate.updateFirst(
        Query.query(Criteria.where("_id").is(player.getId())), update, UserDocument.class);
  }
}
