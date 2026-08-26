package com.bullscows.auth;

import java.util.Optional;
import org.bson.types.ObjectId;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

/** Repository for the {@code refreshtokens} collection. */
@Repository
public interface RefreshTokenRepository extends MongoRepository<RefreshTokenDocument, ObjectId> {

  Optional<RefreshTokenDocument> findByToken(String token);

  /** Used by the refresh flow, which validates the token against its owner. */
  Optional<RefreshTokenDocument> findByTokenAndUser(String token, ObjectId user);

  void deleteByUser(ObjectId user);
}
