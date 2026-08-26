package com.bullscows;

import com.bullscows.auth.security.JwtProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Application entry point.
 *
 * <p>Redis backs the shared game-state and presence stores (Phase 4), replacing
 * the Node server's in-process {@code activeGames} / {@code userSockets} maps.
 * Run it locally with {@code docker compose up -d}.
 */
@SpringBootApplication
@EnableConfigurationProperties({JwtProperties.class, com.bullscows.config.SocketIoProperties.class})
@EnableScheduling
public class BullsCowsApplication {

  public static void main(String[] args) {
    SpringApplication.run(BullsCowsApplication.class, args);
  }
}
