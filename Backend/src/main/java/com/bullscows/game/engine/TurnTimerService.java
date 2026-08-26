package com.bullscows.game.engine;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;

/**
 * Hard-mode turn countdown, porting {@code sockets/timerManager.js}.
 *
 * <p>Replaces Node's per-room {@code setInterval} with a scheduled task. The
 * handles stay in process memory rather than Redis — a timer is bound to the
 * thread that runs it, so it cannot be shared. That means the instance which
 * started a match owns its clock; with several instances behind a load
 * balancer, rooms would need pinning or a distributed scheduler.
 *
 * <p>Every tick is delivered through the supplied callback, which is expected
 * to persist state and broadcast. Timers are cancelled on match end, round end
 * and disconnect, so an abandoned room cannot keep ticking forever.
 */
@Component
public class TurnTimerService {

  private static final Logger log = LoggerFactory.getLogger(TurnTimerService.class);

  /** Seconds per turn in hard mode; matches {@code TIMER_DURATION}. */
  public static final int TURN_SECONDS = 30;

  private static final long TICK_MILLIS = 1000L;

  private final ThreadPoolTaskScheduler scheduler;
  private final Map<String, ScheduledFuture<?>> timers = new ConcurrentHashMap<>();

  public TurnTimerService(ThreadPoolTaskScheduler socketTaskScheduler) {
    this.scheduler = socketTaskScheduler;
  }

  /**
   * (Re)starts the countdown for a room.
   *
   * @param onTick receives the remaining seconds each second
   * @param onTimeout runs once when the countdown reaches zero
   */
  public void start(String roomCode, Consumer<Integer> onTick, Runnable onTimeout) {
    stop(roomCode);

    // Countdown state is local to the task; the authoritative copy is written
    // to the game state by the onTick callback.
    final int[] remaining = {TURN_SECONDS};

    ScheduledFuture<?> future =
        scheduler.scheduleAtFixedRate(
            () -> {
              try {
                remaining[0]--;
                if (remaining[0] > 0) {
                  onTick.accept(remaining[0]);
                  return;
                }
                // Cancel before firing so a slow timeout handler cannot be
                // re-entered by the next tick.
                stop(roomCode);
                onTick.accept(0);
                onTimeout.run();
              } catch (RuntimeException e) {
                log.error("Turn timer failed for room {}", roomCode, e);
                stop(roomCode);
              }
            },
            java.time.Duration.ofMillis(TICK_MILLIS));

    timers.put(roomCode, future);
  }

  /** Cancels a room's timer if one is running. */
  public void stop(String roomCode) {
    ScheduledFuture<?> existing = timers.remove(roomCode);
    if (existing != null) {
      existing.cancel(false);
    }
  }

  public boolean isRunning(String roomCode) {
    ScheduledFuture<?> future = timers.get(roomCode);
    return future != null && !future.isCancelled() && !future.isDone();
  }
}
