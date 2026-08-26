package com.bullscows.friend;

import com.bullscows.common.exception.ApiException;
import com.bullscows.friend.dto.FriendDtos.AcceptResult;
import com.bullscows.friend.dto.FriendDtos.FriendSummary;
import com.bullscows.friend.dto.FriendDtos.IncomingRequest;
import com.bullscows.friend.dto.FriendDtos.OutgoingRequest;
import com.bullscows.friend.dto.FriendDtos.PendingRequests;
import com.bullscows.friend.dto.FriendDtos.PublicProfile;
import com.bullscows.friend.dto.FriendDtos.RelationshipProfile;
import com.bullscows.friend.dto.FriendDtos.RequestUser;
import com.bullscows.friend.dto.FriendDtos.SendResult;
import com.bullscows.friend.dto.FriendDtos.SimpleResult;
import com.bullscows.user.UserDocument;
import com.bullscows.user.UserRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.bson.types.ObjectId;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Friend system business logic, porting {@code services/friendService.js}.
 *
 * <p>Friendships and requests are stored as embedded arrays on both users, so
 * every mutation touches two documents. The Node version issued two independent
 * {@code .save()} calls with no transaction, which could leave the pair
 * inconsistent if the second failed. These methods are {@link Transactional}
 * instead — MongoDB Atlas is a replica set, so multi-document transactions are
 * available.
 *
 * <p>Behavioral parity is preserved elsewhere, including the quirk that sending
 * a request to someone who has already requested you <b>auto-accepts</b> rather
 * than creating a second pending request.
 */
@Service
public class FriendService {

  private static final int SEARCH_LIMIT = 10;
  private static final int MIN_QUERY_LENGTH = 2;

  private final UserRepository userRepository;

  public FriendService(UserRepository userRepository) {
    this.userRepository = userRepository;
  }

  // ── Search ──────────────────────────────────────────────────────────────

  public List<FriendSummary> searchUsers(String query, ObjectId currentUserId) {
    if (query == null || query.trim().length() < MIN_QUERY_LENGTH) {
      throw ApiException.badRequest("Search query must be at least 2 characters");
    }
    String term = query.trim();

    // The Node version interpolated raw input into a $regex. Quoting it keeps
    // the same substring-match behavior while preventing a stray '(' from
    // throwing, and blocking a pathological pattern from pinning CPU.
    String safe = java.util.regex.Pattern.quote(term);

    List<UserDocument> matches =
        term.startsWith("#")
            ? userRepository.searchByUsernameOrUidExcludingSelf(safe, currentUserId)
            : userRepository.searchByUsernameExcludingSelf(safe, currentUserId);

    return matches.stream().limit(SEARCH_LIMIT).map(FriendSummary::from).toList();
  }

  // ── Send / accept / reject / cancel ──────────────────────────────────────

  @Transactional
  public SendResult sendFriendRequest(ObjectId senderId, String targetUid) {
    UserDocument target =
        userRepository.findByUid(targetUid).orElseThrow(() -> ApiException.badRequest("User not found"));

    if (target.getId().equals(senderId)) {
      throw ApiException.badRequest("Cannot send friend request to yourself");
    }

    UserDocument sender = requireUser(senderId, "Sender not found");

    if (containsId(sender.getFriends(), target.getId())) {
      throw ApiException.badRequest("Already friends with this user");
    }

    boolean alreadySent =
        sender.getFriendRequests().getOutgoing().stream()
            .anyMatch(r -> target.getId().equals(r.getTo()));
    if (alreadySent) {
      throw ApiException.badRequest("Friend request already sent");
    }

    // Mutual request → accept instead of stacking a duplicate.
    boolean theyAlreadyAsked =
        sender.getFriendRequests().getIncoming().stream()
            .anyMatch(r -> target.getId().equals(r.getFrom()));
    if (theyAlreadyAsked) {
      AcceptResult accepted = acceptFriendRequest(senderId, target.getId().toHexString());
      return new SendResult(
          accepted.success(),
          accepted.message(),
          new SendResult.TargetUser(target.getUid(), target.getUsername()));
    }

    UserDocument.OutgoingRequest outgoing = new UserDocument.OutgoingRequest();
    outgoing.setId(new ObjectId());
    outgoing.setTo(target.getId());
    outgoing.setStatus("pending");
    outgoing.setCreatedAt(Instant.now());
    sender.getFriendRequests().getOutgoing().add(outgoing);

    UserDocument.IncomingRequest incoming = new UserDocument.IncomingRequest();
    incoming.setId(new ObjectId());
    incoming.setFrom(sender.getId());
    incoming.setStatus("pending");
    incoming.setCreatedAt(Instant.now());
    target.getFriendRequests().getIncoming().add(incoming);

    userRepository.save(sender);
    userRepository.save(target);

    return new SendResult(
        true, "Friend request sent", new SendResult.TargetUser(target.getUid(), target.getUsername()));
  }

  @Transactional
  public AcceptResult acceptFriendRequest(ObjectId userId, String requesterIdRaw) {
    ObjectId requesterId = toObjectId(requesterIdRaw, "User not found");

    UserDocument user = requireUser(userId, "User not found");
    UserDocument requester = requireUser(requesterId, "User not found");

    boolean removed =
        user.getFriendRequests().getIncoming().removeIf(r -> requesterId.equals(r.getFrom()));
    if (!removed) {
      throw ApiException.badRequest("Friend request not found");
    }
    requester.getFriendRequests().getOutgoing().removeIf(r -> userId.equals(r.getTo()));

    // Guard against duplicates so re-accepting cannot double-add.
    if (!containsId(user.getFriends(), requesterId)) {
      user.getFriends().add(requesterId);
    }
    if (!containsId(requester.getFriends(), userId)) {
      requester.getFriends().add(userId);
    }

    userRepository.save(user);
    userRepository.save(requester);

    return new AcceptResult(
        true,
        "Friend request accepted",
        new AcceptResult.NewFriend(
            requester.getId().toHexString(),
            requester.getUid(),
            requester.getUsername(),
            requester.isOnline()));
  }

  @Transactional
  public SimpleResult rejectFriendRequest(ObjectId userId, String requesterIdRaw) {
    ObjectId requesterId = toObjectId(requesterIdRaw, "Friend request not found");
    UserDocument user = requireUser(userId, "User not found");

    boolean removed =
        user.getFriendRequests().getIncoming().removeIf(r -> requesterId.equals(r.getFrom()));
    if (!removed) {
      throw ApiException.badRequest("Friend request not found");
    }
    userRepository.save(user);

    // Mirror-side cleanup is best effort, matching the original's tolerance
    // for a requester who no longer exists.
    userRepository
        .findById(requesterId)
        .ifPresent(
            requester -> {
              if (requester.getFriendRequests().getOutgoing().removeIf(r -> userId.equals(r.getTo()))) {
                userRepository.save(requester);
              }
            });

    return new SimpleResult(true, "Friend request rejected");
  }

  @Transactional
  public SimpleResult cancelFriendRequest(ObjectId userId, String targetIdRaw) {
    ObjectId targetId = toObjectId(targetIdRaw, "Friend request not found");
    UserDocument user = requireUser(userId, "User not found");

    boolean removed =
        user.getFriendRequests().getOutgoing().removeIf(r -> targetId.equals(r.getTo()));
    if (!removed) {
      throw ApiException.badRequest("Friend request not found");
    }
    userRepository.save(user);

    userRepository
        .findById(targetId)
        .ifPresent(
            target -> {
              if (target.getFriendRequests().getIncoming().removeIf(r -> userId.equals(r.getFrom()))) {
                userRepository.save(target);
              }
            });

    return new SimpleResult(true, "Friend request cancelled");
  }

  @Transactional
  public SimpleResult removeFriend(ObjectId userId, String friendIdRaw) {
    ObjectId friendId = toObjectId(friendIdRaw, "User not found");
    UserDocument user = requireUser(userId, "User not found");

    // Unconditionally successful, as before — removing a non-friend is a no-op
    // rather than an error.
    user.getFriends().removeIf(id -> friendId.equals(id));
    userRepository.save(user);

    userRepository
        .findById(friendId)
        .ifPresent(
            friend -> {
              friend.getFriends().removeIf(id -> userId.equals(id));
              userRepository.save(friend);
            });

    return new SimpleResult(true, "Friend removed");
  }

  // ── Queries ─────────────────────────────────────────────────────────────

  /** Replaces {@code .populate('friends', ...)} with one batched lookup. */
  public List<FriendSummary> getFriendsList(ObjectId userId) {
    UserDocument user = requireUser(userId, "User not found");
    if (user.getFriends().isEmpty()) {
      return List.of();
    }
    Map<ObjectId, UserDocument> byId = loadUsers(user.getFriends());

    // Preserve stored order; skip ids whose user no longer exists, which is
    // what populate did with dangling references.
    return user.getFriends().stream()
        .map(byId::get)
        .filter(Objects::nonNull)
        .map(FriendSummary::from)
        .toList();
  }

  public PendingRequests getPendingRequests(ObjectId userId) {
    UserDocument user = requireUser(userId, "User not found");

    List<ObjectId> referenced = new ArrayList<>();
    user.getFriendRequests().getIncoming().forEach(r -> referenced.add(r.getFrom()));
    user.getFriendRequests().getOutgoing().forEach(r -> referenced.add(r.getTo()));
    Map<ObjectId, UserDocument> byId = loadUsers(referenced);

    List<IncomingRequest> incoming =
        user.getFriendRequests().getIncoming().stream()
            .map(
                r ->
                    Optional.ofNullable(byId.get(r.getFrom()))
                        .map(
                            from ->
                                new IncomingRequest(
                                    hex(r.getId()),
                                    RequestUser.from(from),
                                    r.getStatus(),
                                    r.getCreatedAt()))
                        .orElse(null))
            .filter(Objects::nonNull)
            .toList();

    List<OutgoingRequest> outgoing =
        user.getFriendRequests().getOutgoing().stream()
            .map(
                r ->
                    Optional.ofNullable(byId.get(r.getTo()))
                        .map(
                            to ->
                                new OutgoingRequest(
                                    hex(r.getId()),
                                    RequestUser.from(to),
                                    r.getStatus(),
                                    r.getCreatedAt()))
                        .orElse(null))
            .filter(Objects::nonNull)
            .toList();

    return new PendingRequests(incoming, outgoing);
  }

  public PublicProfile getUserByUid(String uid) {
    return PublicProfile.from(
        userRepository.findByUid(uid).orElseThrow(() -> ApiException.notFound("User not found")));
  }

  /** Public profile plus the caller's relationship to it. */
  public RelationshipProfile getUserById(ObjectId currentUserId, String userIdRaw) {
    ObjectId targetId = toObjectId(userIdRaw, "User not found");
    UserDocument target =
        userRepository.findById(targetId).orElseThrow(() -> ApiException.notFound("User not found"));
    UserDocument current = requireUser(currentUserId, "User not found");

    boolean isFriend = containsId(current.getFriends(), targetId);
    boolean hasPending =
        current.getFriendRequests().getOutgoing().stream()
            .anyMatch(r -> targetId.equals(r.getTo()));
    boolean hasIncoming =
        current.getFriendRequests().getIncoming().stream()
            .anyMatch(r -> targetId.equals(r.getFrom()));

    return new RelationshipProfile(
        target.getId().toHexString(),
        target.getUid(),
        target.getUsername(),
        new PublicProfile.FullStats(
            target.getStats().getTotalGames(),
            target.getStats().getWins(),
            target.getStats().getLosses()),
        target.isOnline(),
        target.getCreatedAt(),
        target.getFriends().stream().map(ObjectId::toHexString).toList(),
        isFriend,
        hasPending,
        hasIncoming,
        targetId.equals(currentUserId));
  }

  // ── Helpers ─────────────────────────────────────────────────────────────

  private Map<ObjectId, UserDocument> loadUsers(List<ObjectId> ids) {
    if (ids.isEmpty()) {
      return Map.of();
    }
    Map<ObjectId, UserDocument> byId = new HashMap<>();
    userRepository.findAllById(ids).forEach(u -> byId.put(u.getId(), u));
    return byId;
  }

  private UserDocument requireUser(ObjectId id, String message) {
    return userRepository.findById(id).orElseThrow(() -> ApiException.badRequest(message));
  }

  private static boolean containsId(List<ObjectId> ids, ObjectId id) {
    return ids.stream().anyMatch(id::equals);
  }

  private static ObjectId toObjectId(String raw, String message) {
    if (raw == null || !ObjectId.isValid(raw)) {
      throw ApiException.badRequest(message);
    }
    return new ObjectId(raw);
  }

  private static String hex(ObjectId id) {
    return id == null ? null : id.toHexString();
  }
}
