package com.bullscows.user;

import java.util.List;
import java.util.Optional;
import org.bson.types.ObjectId;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.stereotype.Repository;

/**
 * Repository for the {@code users} collection.
 *
 * <p>Query methods mirror the lookups performed by the Node services
 * ({@code authService.js}, {@code friendService.js}).
 *
 * <p>Atomic counter/array updates ({@code $inc} on stats, capped {@code $push}
 * on matchHistory) are deliberately absent here — they require MongoTemplate
 * and arrive with the match-recording service in Phase 6 (plan task 45).
 */
@Repository
public interface UserRepository extends MongoRepository<UserDocument, ObjectId> {

  Optional<UserDocument> findByEmail(String email);

  Optional<UserDocument> findByUsername(String username);

  Optional<UserDocument> findByUid(String uid);

  Optional<UserDocument> findByGoogleId(String googleId);

  boolean existsByEmail(String email);

  boolean existsByUsername(String username);

  /**
   * Case-insensitive username search excluding the caller, mirroring
   * {@code friendService.searchUsers}.
   *
   * <p>The Node version built a {@code $regex} from raw user input. That is
   * reproduced here, but note the input must be regex-escaped by the caller in
   * Phase 3 — an unescaped {@code (} would otherwise throw, and a pathological
   * pattern could pin CPU.
   */
  @Query("{ '_id': { $ne: ?1 }, 'username': { $regex: ?0, $options: 'i' } }")
  List<UserDocument> searchByUsernameExcludingSelf(String usernameRegex, ObjectId excludeId);

  /** Variant that also matches the public {@code uid}, used for '#'-prefixed queries. */
  @Query(
      "{ '_id': { $ne: ?1 }, $or: [ { 'username': { $regex: ?0, $options: 'i' } },"
          + " { 'uid': { $regex: ?0, $options: 'i' } } ] }")
  List<UserDocument> searchByUsernameOrUidExcludingSelf(String regex, ObjectId excludeId);
}
