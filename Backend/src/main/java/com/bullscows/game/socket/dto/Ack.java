package com.bullscows.game.socket.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The acknowledgement payload every callback-style socket event returns.
 *
 * <p>All Node handlers replied with {@code { success, message?, ...data }}, and
 * the React stores branch on {@code response.success} then read named fields
 * beside it (for example {@code response.room}). This builds that flat shape.
 *
 * <p>A {@link LinkedHashMap} rather than a record because the extra keys differ
 * per event; nulls are omitted so an absent {@code message} does not appear.
 */
public final class Ack {

  private Ack() {}

  public static Map<String, Object> success() {
    Map<String, Object> ack = new LinkedHashMap<>();
    ack.put("success", true);
    return ack;
  }

  /** Success plus one named payload field, e.g. {@code data("room", room)}. */
  public static Map<String, Object> data(String key, Object value) {
    Map<String, Object> ack = success();
    ack.put(key, value);
    return ack;
  }

  public static Map<String, Object> successMessage(String message) {
    Map<String, Object> ack = success();
    ack.put("message", message);
    return ack;
  }

  /** Failure with the user-facing message the client surfaces verbatim. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static Map<String, Object> error(String message) {
    Map<String, Object> ack = new LinkedHashMap<>();
    ack.put("success", false);
    ack.put("message", message);
    return ack;
  }
}
