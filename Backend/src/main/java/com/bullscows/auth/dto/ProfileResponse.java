package com.bullscows.auth.dto;

import com.bullscows.user.UserDocument;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.List;
import org.bson.types.ObjectId;

/**
 * Response body for {@code GET /api/auth/profile}.
 *
 * <p>The Express handler returned the Mongoose document as-is (with
 * {@code password} excluded by the schema's {@code select: false}), and the
 * React store assigns the whole body to {@code user}. This mirrors that shape.
 *
 * <p>Modelled explicitly rather than serializing {@link UserDocument} directly
 * so that {@code password} can never be exposed by an accidental annotation
 * change — the field simply has nowhere to go. {@code ProfilePage.jsx} reads
 * {@code stats}, {@code matchHistory} (including each entry's {@code _id}),
 * {@code friends} and {@code createdAt}, so all are included.
 */
public record ProfileResponse(
    @JsonProperty("_id") String id,
    String uid,
    String username,
    String email,
    String provider,
    Stats stats,
    List<String> friends,
    FriendRequests friendRequests,
    List<MatchEntry> matchHistory,
    boolean isOnline,
    Instant createdAt,
    Instant updatedAt) {

  public record Stats(int totalGames, int wins, int losses) {}

  public record FriendRequests(List<Incoming> incoming, List<Outgoing> outgoing) {}

  public record Incoming(
      @JsonProperty("_id") String id, String from, String status, Instant createdAt) {}

  public record Outgoing(
      @JsonProperty("_id") String id, String to, String status, Instant createdAt) {}

  /** One match-history entry; {@code _id} is used as the React list key. */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record MatchEntry(
      @JsonProperty("_id") String id,
      String opponent,
      String opponentName,
      String result,
      String score,
      Integer format,
      Integer digits,
      String difficulty,
      Instant playedAt) {}

  public static ProfileResponse from(UserDocument u) {
    return new ProfileResponse(
        u.getId().toHexString(),
        u.getUid(),
        u.getUsername(),
        u.getEmail(),
        u.getProvider(),
        new Stats(
            u.getStats().getTotalGames(), u.getStats().getWins(), u.getStats().getLosses()),
        u.getFriends().stream().map(ObjectId::toHexString).toList(),
        new FriendRequests(
            u.getFriendRequests().getIncoming().stream()
                .map(
                    r ->
                        new Incoming(
                            hex(r.getId()), hex(r.getFrom()), r.getStatus(), r.getCreatedAt()))
                .toList(),
            u.getFriendRequests().getOutgoing().stream()
                .map(
                    r ->
                        new Outgoing(
                            hex(r.getId()), hex(r.getTo()), r.getStatus(), r.getCreatedAt()))
                .toList()),
        u.getMatchHistory().stream()
            .map(
                m ->
                    new MatchEntry(
                        hex(m.getId()),
                        hex(m.getOpponent()),
                        m.getOpponentName(),
                        m.getResult(),
                        m.getScore(),
                        m.getFormat(),
                        m.getDigits(),
                        m.getDifficulty(),
                        m.getPlayedAt()))
            .toList(),
        u.isOnline(),
        u.getCreatedAt(),
        u.getUpdatedAt());
  }

  private static String hex(ObjectId id) {
    return id == null ? null : id.toHexString();
  }
}
