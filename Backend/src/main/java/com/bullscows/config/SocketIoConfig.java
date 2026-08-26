package com.bullscows.config;

import com.corundumstudio.socketio.Configuration;
import com.corundumstudio.socketio.SocketIOServer;
import com.bullscows.game.socket.SocketJsonSupport;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import java.util.Arrays;

/**
 * Builds the netty-socketio server, replacing {@code initializeSocket()} in
 * {@code socketManager.js}.
 *
 * <p>This speaks the Socket.IO protocol itself, which is what lets the React
 * client keep using {@code socket.io-client} unchanged — Spring's native
 * WebSocket/STOMP stack cannot talk to it.
 *
 * <p>The server is created here but started by {@code SocketIoRunner}, so that
 * event handlers are registered before the port accepts connections.
 */
@org.springframework.context.annotation.Configuration
public class SocketIoConfig {

  @Bean
  public SocketIOServer socketIOServer(
      SocketIoProperties properties,
      @Value("${app.client-url}") String clientUrl,
      Environment environment) {

    Configuration config = new Configuration();
    config.setPort(properties.port());
    if (properties.hostname() != null && !properties.hostname().isBlank()) {
      config.setHostname(properties.hostname());
    }

    // No AuthorizationListener: the client's auth payload only arrives in the
    // CONNECT packet, after this stage. Authentication happens at @OnConnect
    // instead — see SocketAuthorizationListener's javadoc.

    // Mirrors the Express/Socket.IO CORS handling: any origin outside
    // production, the configured allow-list within it. netty-socketio takes a
    // single string, so the list is joined; "*" cannot be used together with
    // credentials.
    boolean production = Arrays.asList(environment.getActiveProfiles()).contains("prod");
    config.setOrigin(
        production ? String.join(",", CorsConfig.parseOrigins(clientUrl)) : null);

    config.setPingInterval(properties.pingInterval());
    config.setPingTimeout(properties.pingTimeout());
    config.setUpgradeTimeout(properties.upgradeTimeout());

    // netty-socketio builds its own Jackson mapper, which has no JSR-310
    // module registered. Without this, any payload containing an Instant (the
    // `timestamp` on room-message and game-invite) fails to serialize and the
    // event is silently dropped — the emit succeeds, the client just never
    // receives anything. Registering the module makes those fields ISO strings,
    // matching what the Node server sent.
    config.setJsonSupport(new SocketJsonSupport());

    return new SocketIOServer(config);
  }
}
