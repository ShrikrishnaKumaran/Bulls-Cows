package com.bullscows.auth.dto;

import com.bullscows.user.UserDocument;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;

/**
 * Response body for register / login / google.
 *
 * <p>The field set here is <b>exact</b>, not merely sufficient. The React store
 * destructures the response as:
 *
 * <pre>{@code const { accessToken, ...user } = response.data;}</pre>
 *
 * <p>so every key that is not {@code accessToken} silently becomes part of the
 * persisted user object. Adding a field here (a timestamp, a role, {@code __v})
 * would pollute client state; removing one breaks the UI, which reads
 * {@code user.uid}, {@code user._id} and {@code user.username}.
 *
 * <p>{@code _id} is serialized as a plain hex string — the ObjectId's extended
 * JSON form ({@code {"$oid": "..."}}) would not match what the client compares
 * against socket payload ids.
 */
@JsonPropertyOrder({"_id", "uid", "username", "email", "accessToken"})
public record AuthResponse(
    @JsonProperty("_id") String id,
    String uid,
    String username,
    String email,
    String accessToken) {

  public static AuthResponse from(UserDocument user, String accessToken) {
    return new AuthResponse(
        user.getId().toHexString(),
        user.getUid(),
        user.getUsername(),
        user.getEmail(),
        accessToken);
  }
}
