package com.bullscows.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.mongodb.MongoDatabaseFactory;
import org.springframework.data.mongodb.MongoTransactionManager;
import org.springframework.data.mongodb.config.EnableMongoAuditing;

/**
 * Enables auditing so {@code @CreatedDate} / {@code @LastModifiedDate} are
 * populated on save.
 *
 * <p>This reproduces Mongoose's {@code { timestamps: true }} option, which
 * maintained {@code createdAt} / {@code updatedAt} on the users, rooms, and
 * refreshtokens collections. Without this annotation Spring leaves those fields
 * null and a save would <b>erase</b> the existing timestamps on live documents.
 */
@Configuration
@EnableMongoAuditing
public class MongoConfig {

  /**
   * Enables {@code @Transactional} for MongoDB.
   *
   * <p>Needed by the friend operations, which mutate two user documents per
   * call (both sides of a request or friendship). The Node version issued two
   * independent {@code save()} calls, so a failure between them left the pair
   * inconsistent — one user friended, the other not.
   *
   * <p>Requires a replica set. Atlas is one, so this works against the live
   * cluster; a bare standalone {@code mongod} would reject transactions.
   */
  @Bean
  public MongoTransactionManager mongoTransactionManager(MongoDatabaseFactory databaseFactory) {
    return new MongoTransactionManager(databaseFactory);
  }
}
