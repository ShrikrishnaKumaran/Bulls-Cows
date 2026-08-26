package com.bullscows.config;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.PropertyAccessor;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Redis wiring for the shared game-state and presence stores.
 *
 * <p>A {@link StringRedisTemplate} is used with explicit JSON serialization
 * rather than Spring's default JDK serializer: values stay human-readable in
 * {@code redis-cli}, and they do not break when a class is renamed or moved,
 * which JDK-serialized payloads would.
 */
@Configuration
public class RedisConfig {

  @Bean
  public StringRedisTemplate stringRedisTemplate(RedisConnectionFactory connectionFactory) {
    return new StringRedisTemplate(connectionFactory);
  }

  /**
   * Mapper dedicated to Redis payloads.
   *
   * <p>Separate from the HTTP {@code ObjectMapper} so that response-shaping
   * choices (property inclusion, naming) can never silently alter how state is
   * persisted. Registers {@link JavaTimeModule} because {@code GameState} logs
   * carry {@link java.time.Instant} timestamps.
   */
  @Bean("redisObjectMapper")
  public ObjectMapper redisObjectMapper() {
    ObjectMapper mapper = new ObjectMapper();
    mapper.registerModule(new JavaTimeModule());
    mapper.disable(
        com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    // Serialize private fields directly; the state classes are plain POJOs and
    // this keeps the stored shape aligned with the Node original.
    mapper.setVisibility(PropertyAccessor.FIELD, JsonAutoDetect.Visibility.ANY);
    return mapper;
  }
}
