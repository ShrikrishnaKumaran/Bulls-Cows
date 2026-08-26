package com.bullscows.friend;

import com.bullscows.auth.security.CurrentUser;
import com.bullscows.friend.dto.FriendDtos.AcceptResult;
import com.bullscows.friend.dto.FriendDtos.CancelRequest;
import com.bullscows.friend.dto.FriendDtos.FriendSummary;
import com.bullscows.friend.dto.FriendDtos.PendingRequests;
import com.bullscows.friend.dto.FriendDtos.PublicProfile;
import com.bullscows.friend.dto.FriendDtos.RelationshipProfile;
import com.bullscows.friend.dto.FriendDtos.RequesterRequest;
import com.bullscows.friend.dto.FriendDtos.SendRequest;
import com.bullscows.friend.dto.FriendDtos.SendResult;
import com.bullscows.friend.dto.FriendDtos.SimpleResult;
import com.bullscows.user.UserDocument;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Friend endpoints, porting {@code routes/friends.js} + {@code friendController.js}.
 *
 * <p>All routes require authentication — the Express router applied
 * {@code router.use(protect)} to the whole group, which the security config
 * reproduces via its "any other request" rule.
 *
 * <p>Paths are ordered so the literal segments ({@code /search}, {@code /requests})
 * are declared before the {@code /{friendId}} style matchers, mirroring the
 * Express registration order.
 */
@RestController
@RequestMapping("/api/friends")
public class FriendController {

  private final FriendService friendService;

  public FriendController(FriendService friendService) {
    this.friendService = friendService;
  }

  /** {@code GET /api/friends/search?q=...} */
  @GetMapping("/search")
  public List<FriendSummary> search(
      @RequestParam(name = "q", required = false) String query, @CurrentUser UserDocument user) {
    return friendService.searchUsers(query, user.getId());
  }

  /** {@code GET /api/friends} — the caller's friends list. */
  @GetMapping
  public List<FriendSummary> list(@CurrentUser UserDocument user) {
    return friendService.getFriendsList(user.getId());
  }

  /** {@code GET /api/friends/requests} */
  @GetMapping("/requests")
  public PendingRequests requests(@CurrentUser UserDocument user) {
    return friendService.getPendingRequests(user.getId());
  }

  /** {@code GET /api/friends/user/{uid}} — public profile by short UID. */
  @GetMapping("/user/{uid}")
  public PublicProfile byUid(@PathVariable String uid) {
    return friendService.getUserByUid(uid);
  }

  /** {@code GET /api/friends/profile/{userId}} — profile plus relationship flags. */
  @GetMapping("/profile/{userId}")
  public RelationshipProfile byId(
      @PathVariable String userId, @CurrentUser UserDocument user) {
    return friendService.getUserById(user.getId(), userId);
  }

  /** {@code POST /api/friends/request} — body {@code { targetUid }}. */
  @PostMapping("/request")
  public SendResult sendRequest(
      @Valid @RequestBody SendRequest body, @CurrentUser UserDocument user) {
    return friendService.sendFriendRequest(user.getId(), body.targetUid());
  }

  /** {@code POST /api/friends/accept} — body {@code { requesterId }}. */
  @PostMapping("/accept")
  public AcceptResult accept(
      @Valid @RequestBody RequesterRequest body, @CurrentUser UserDocument user) {
    return friendService.acceptFriendRequest(user.getId(), body.requesterId());
  }

  /** {@code POST /api/friends/reject} — body {@code { requesterId }}. */
  @PostMapping("/reject")
  public SimpleResult reject(
      @Valid @RequestBody RequesterRequest body, @CurrentUser UserDocument user) {
    return friendService.rejectFriendRequest(user.getId(), body.requesterId());
  }

  /** {@code POST /api/friends/cancel} — body {@code { targetId }}. */
  @PostMapping("/cancel")
  public SimpleResult cancel(
      @Valid @RequestBody CancelRequest body, @CurrentUser UserDocument user) {
    return friendService.cancelFriendRequest(user.getId(), body.targetId());
  }

  /** {@code DELETE /api/friends/{friendId}} */
  @DeleteMapping("/{friendId}")
  public SimpleResult remove(@PathVariable String friendId, @CurrentUser UserDocument user) {
    return friendService.removeFriend(user.getId(), friendId);
  }
}
