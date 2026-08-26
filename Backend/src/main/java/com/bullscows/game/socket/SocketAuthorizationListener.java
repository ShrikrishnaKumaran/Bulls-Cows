package com.bullscows.game.socket;

import com.bullscows.auth.security.TokenService;
import com.bullscows.user.UserDocument;
import com.bullscows.user.UserRepository;
import com.corundumstudio.socketio.HandshakeData;
import com.corundumstudio.socketio.SocketIOClient;
import java.util.Map;
import java.util.Optional;
import org.bson.types.ObjectId;
import org.springframework.stereotype.Component;

/**
 * Resolves and validates the JWT a Socket.IO client presents, replacing the
 * {@code io.use(...)} middleware in {@code socketManager.js}.
 *
 * <p><b>Why this is not a netty-socketio {@code AuthorizationListener}:</b> the
 * client sends {@code io(url, { auth: { token } })}, and Socket.IO v4 transmits
 * that payload in the <i>CONNECT packet</i>, which is sent only after the
 * Engine.IO transport handshake completes. {@code AuthorizationListener} runs
 * during that earlier handshake, when the auth payload does not exist yet —
 * verified against the real client, whose opening request carries no token in
 * any header or query parameter. Authorizing there would reject every
 * connection.
 *
 * <p>So validation happens at {@code @OnConnect} instead (see
 * {@link ConnectionHandler}), where {@link HandshakeData#getAuthToken()} is
 * populated. An unauthenticated client is disconnected immediately, which
 * surfaces on the client as a closed connection; {@code useSocket.js} treats
 * that like any other connection failure.
 */
@Component
public class SocketAuthorizationListener {

  private final TokenService tokenService;
  private final UserRepository userRepository;

  public SocketAuthorizationListener(TokenService tokenService, UserRepository userRepository) {
    this.tokenService = tokenService;
    this.userRepository = userRepository;
  }

  /** @return the authenticated user for this client, or empty if the token is bad. */
  public Optional<UserDocument> authenticate(SocketIOClient client) {
    return extractToken(client.getHandshakeData())
        .flatMap(tokenService::verifyAccessToken)
        .flatMap(this::loadUser);
  }

  /**
   * Reads the token from the CONNECT auth payload, falling back to the query
   * string (which some clients and proxies use instead).
   */
  private Optional<String> extractToken(HandshakeData data) {
    Object auth = data.getAuthToken();
    if (auth instanceof Map<?, ?> map) {
      Object token = map.get("token");
      if (token instanceof String s && !s.isBlank()) {
        return Optional.of(s);
      }
    }
    if (auth instanceof String s && !s.isBlank()) {
      return Optional.of(s);
    }

    String queryToken = data.getSingleUrlParam("token");
    return (queryToken == null || queryToken.isBlank())
        ? Optional.empty()
        : Optional.of(queryToken);
  }

  private Optional<UserDocument> loadUser(String userId) {
    if (!ObjectId.isValid(userId)) {
      return Optional.empty();
    }
    return userRepository.findById(new ObjectId(userId));
  }
}
