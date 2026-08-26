package com.bullscows.game.socket;

import com.corundumstudio.socketio.SocketIOServer;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Owns the Socket.IO server lifecycle.
 *
 * <p>Started on {@link ApplicationReadyEvent} rather than at bean creation, so
 * every {@code @OnEvent} handler is registered (and Mongo/Redis are up) before
 * the port begins accepting connections. Otherwise a client that reconnects the
 * instant the process starts could hit a half-wired server.
 */
@Component
public class SocketIoRunner {

  private static final Logger log = LoggerFactory.getLogger(SocketIoRunner.class);

  private final SocketIOServer server;
  private final boolean enabled;

  private volatile boolean started;

  public SocketIoRunner(
      SocketIOServer server, @Value("${app.socket.enabled:true}") boolean enabled) {
    this.server = server;
    this.enabled = enabled;
  }

  @EventListener(ApplicationReadyEvent.class)
  public void start() {
    if (!enabled) {
      // Integration tests load several application contexts in one JVM, and a
      // fixed listener port cannot be bound twice — the second context would
      // die with "Address already in use" and cascade into every later test.
      // Tests that exercise sockets drive them over the wire against a running
      // server instead.
      log.info("Socket.IO server disabled (app.socket.enabled=false)");
      return;
    }
    server.start();
    started = true;
    log.info("Socket.IO server listening on port {}", server.getConfiguration().getPort());
  }

  @PreDestroy
  public void stop() {
    if (started) {
      log.info("Stopping Socket.IO server");
      server.stop();
      started = false;
    }
  }
}
