package com.bullscows.friend.dto;

import com.bullscows.user.UserDocument;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import java.time.Instant;
import java.util.List;

/**
 * Request and response bodies for the friend endpoints.
 *
 * <p>Shapes mirror what Mongoose {@code .populate(...)} produced, because the
 * React app reads nested user objects rather than raw ids. In particular
 * {@code ProfilePage.jsx} does {@code const user = request.from} and then reads
 * {@code user._id}, {@code user.username}, {@code user.uid} — so {@code from}
 * and {@code to} must be embedded objects, not ObjectId strings.
 */
public final class FriendDtos {

  private FriendDtos() {}

  // ── Requests ──────────────────────────────────────────────────────────

  /** {@code POST /api/friends/request}. */
  public record SendRequest(@NotBlank(message = "User not found") String targetUid) {}

  /** {@code POST /api/friends/accept} and {@code /reject}. */
  public record RequesterRequest(
      @NotBlank(message = "Friend request not found") String requesterId) {}

  /** {@code POST /api/friends/cancel}. */
  public record CancelRequest(@NotBlank(message = "Friend request not found") String targetId) {}

  // ── Responses ─────────────────────────────────────────────────────────

  /**
   * A user as it appears in a friends list or search result.
   *
   * <p>Matches the Mongoose projection
   * {@code 'uid username isOnline stats.totalGames stats.wins'}.
   */
  public record FriendSummary(
      @JsonProperty("_id") String id,
      String uid,
      String username,
      boolean isOnline,
      Stats stats) {

    public record Stats(int totalGames, int wins) {}

    public static FriendSummary from(UserDocument u) {
      return new FriendSummary(
          u.getId().toHexString(),
          u.getUid(),
          u.getUsername(),
          u.isOnline(),
          new Stats(u.getStats().getTotalGames(), u.getStats().getWins()));
    }
  }

  /** Minimal populated user for request entries: {@code 'uid username isOnline'}. */
  public record RequestUser(
      @JsonProperty("_id") String id, String uid, String username, boolean isOnline) {

    public static RequestUser from(UserDocument u) {
      return new RequestUser(
          u.getId().toHexString(), u.getUid(), u.getUsername(), u.isOnline());
    }
  }

  /** One incoming request; {@code from} is populated. */
  public record IncomingRequest(
      @JsonProperty("_id") String id, RequestUser from, String status, Instant createdAt) {}

  /** One outgoing request; {@code to} is populated. */
  public record OutgoingRequest(
      @JsonProperty("_id") String id, RequestUser to, String status, Instant createdAt) {}

  /** {@code GET /api/friends/requests}. */
  public record PendingRequests(
      List<IncomingRequest> incoming, List<OutgoingRequest> outgoing) {}

  /**
   * Public profile for {@code GET /api/friends/user/:uid}.
   *
   * <p>Projection: {@code 'uid username stats isOnline createdAt'}.
   */
  public record PublicProfile(
      @JsonProperty("_id") String id,
      String uid,
      String username,
      FullStats stats,
      boolean isOnline,
      Instant createdAt) {

    public record FullStats(int totalGames, int wins, int losses) {}

    public static PublicProfile from(UserDocument u) {
      return new PublicProfile(
          u.getId().toHexString(),
          u.getUid(),
          u.getUsername(),
          new FullStats(
              u.getStats().getTotalGames(), u.getStats().getWins(), u.getStats().getLosses()),
          u.isOnline(),
          u.getCreatedAt());
    }
  }

  /**
   * {@code GET /api/friends/profile/:userId} — a public profile plus the
   * caller's relationship to it, which the UI uses to pick which button
   * ("Add" / "Pending" / "Accept") to render.
   */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record RelationshipProfile(
      @JsonProperty("_id") String id,
      String uid,
      String username,
      PublicProfile.FullStats stats,
      boolean isOnline,
      Instant createdAt,
      List<String> friends,
      boolean isFriend,
      boolean hasPendingRequest,
      boolean hasIncomingRequest,
      boolean isSelf) {}

  /** Generic {@code { success, message }} acknowledgement. */
  public record SimpleResult(boolean success, String message) {}

  /** {@code POST /api/friends/request} result, echoing the target user. */
  public record SendResult(boolean success, String message, TargetUser targetUser) {
    public record TargetUser(String uid, String username) {}
  }

  /** {@code POST /api/friends/accept} result, echoing the new friend. */
  public record AcceptResult(boolean success, String message, NewFriend friend) {
    public record NewFriend(
        @JsonProperty("_id") String id, String uid, String username, boolean isOnline) {}
  }
}
