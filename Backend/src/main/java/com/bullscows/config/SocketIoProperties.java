package com.bullscows.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Socket.IO server settings bound from {@code app.socket.*}.
 *
 * <p>netty-socketio runs its own Netty listener rather than sharing Tomcat's,
 * so it needs a port of its own. In production both are fronted by the same
 * host, and the client connects to {@code VITE_SOCKET_URL}.
 *
 * @param port the port the Socket.IO server binds
 * @param hostname bind address; empty means all interfaces
 * @param pingInterval heartbeat interval in ms (Engine.IO default 25000)
 * @param pingTimeout how long to wait for a heartbeat reply in ms (default 20000)
 * @param upgradeTimeout how long a transport upgrade may take in ms
 */
@ConfigurationProperties(prefix = "app.socket")
public record SocketIoProperties(
    Integer port,
    String hostname,
    Integer pingInterval,
    Integer pingTimeout,
    Integer upgradeTimeout) {

  public SocketIoProperties {
    if (port == null) {
      port = 5001;
    }
    // Engine.IO defaults, matching what the Node server negotiated. The client
    // adopts whatever the server advertises in its handshake, so these only
    // need to be sane rather than identical.
    if (pingInterval == null) {
      pingInterval = 25_000;
    }
    if (pingTimeout == null) {
      pingTimeout = 20_000;
    }
    if (upgradeTimeout == null) {
      upgradeTimeout = 10_000;
    }
  }
}
