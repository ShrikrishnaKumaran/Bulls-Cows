package com.bullscows.game.socket;

import com.corundumstudio.socketio.protocol.JacksonJsonSupport;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

/**
 * JSON codec for socket payloads, matching what the Node server put on the wire.
 *
 * <p>netty-socketio builds its own {@link ObjectMapper} rather than using
 * Spring's, and two of its defaults break parity:
 *
 * <ul>
 *   <li>No JSR-310 module, so any payload containing an {@link java.time.Instant}
 *       throws during serialization. The failure is silent from the caller's
 *       point of view — {@code sendEvent} returns normally and the client simply
 *       never receives the event. This affected {@code room-message} and
 *       {@code game-invite}, both of which carry a {@code timestamp}.
 *   <li>{@code WRITE_DATES_AS_TIMESTAMPS} enabled, which renders those
 *       timestamps as epoch numbers ({@code 1787750783.33}). Node sent
 *       {@code new Date()}, which JSON-encodes as an ISO-8601 string.
 * </ul>
 *
 * <p>{@code init} is the hook the library provides for configuring its mapper,
 * so both settings are applied there.
 */
public class SocketJsonSupport extends JacksonJsonSupport {

  public SocketJsonSupport() {
    super(new JavaTimeModule());
  }

  @Override
  protected void init(ObjectMapper objectMapper) {
    super.init(objectMapper);
    objectMapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    // Keep explicit nulls. The Node handlers sent them deliberately — for
    // example `timerDuration: null` on match-start in easy mode — and dropping
    // the key changes the payload shape the client receives.
    objectMapper.setSerializationInclusion(
        com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS);
  }
}
