package com.bullscows.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/** Thread pool backing the hard-mode turn timers. */
@Configuration
public class SchedulerConfig {

  /**
   * Sized for many concurrent rooms: each active hard-mode match holds one
   * repeating task, and a tick does a Redis read/write plus a broadcast, so
   * tasks are short but not instantaneous.
   */
  @Bean
  public ThreadPoolTaskScheduler socketTaskScheduler() {
    ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
    scheduler.setPoolSize(8);
    scheduler.setThreadNamePrefix("turn-timer-");
    scheduler.setRemoveOnCancelPolicy(true);
    // Let in-flight ticks finish so a shutdown cannot leave a half-applied
    // state write behind.
    scheduler.setWaitForTasksToCompleteOnShutdown(true);
    scheduler.setAwaitTerminationSeconds(5);
    return scheduler;
  }
}
