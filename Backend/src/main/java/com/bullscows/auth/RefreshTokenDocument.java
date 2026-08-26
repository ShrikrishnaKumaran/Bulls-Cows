package com.bullscows.auth;

import java.time.Instant;
import org.bson.types.ObjectId;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;

/**
 * Maps the existing {@code refreshtokens} collection.
 *
 * <p>Refresh tokens are persisted so they can be revoked on logout — the JWT
 * itself is stateless, so revocation has to be tracked server-side.
 *
 * <p>A <b>TTL index on {@code expiresAt} with {@code expireAfterSeconds: 0}</b>
 * makes MongoDB delete each document once its own {@code expiresAt} timestamp
 * passes. The Node service also checked expiry in application code; that belt
 * -and-braces behavior is preserved in Phase 2 because TTL eviction runs on a
 * ~60s sweep and is therefore not instantaneous.
 *
 * <p>Note {@code token} is indexed but <b>not unique</b> on the live cluster;
 * that is mirrored here rather than tightened, to avoid changing production
 * index semantics mid-migration.
 */
@Document(collection = "refreshtokens")
public class RefreshTokenDocument {

  @Id private ObjectId id;

  /** Owning user id. Indexed for bulk revocation. */
  private ObjectId user;

  /** The raw refresh JWT. */
  private String token;

  /** TTL anchor — MongoDB removes the document once this passes. */
  private Instant expiresAt;

  /**
   * Explicitly named: the stored key is {@code isRevoked}. Without this a
   * refactor to a plain {@code revoked} field would write a different key and
   * silently treat every existing token as non-revoked.
   */
  @Field("isRevoked")
  private boolean isRevoked;

  @CreatedDate private Instant createdAt;

  @LastModifiedDate private Instant updatedAt;

  @Version
  @Field("__v")
  private Long version;

  public ObjectId getId() {
    return id;
  }

  public void setId(ObjectId id) {
    this.id = id;
  }

  public ObjectId getUser() {
    return user;
  }

  public void setUser(ObjectId user) {
    this.user = user;
  }

  public String getToken() {
    return token;
  }

  public void setToken(String token) {
    this.token = token;
  }

  public Instant getExpiresAt() {
    return expiresAt;
  }

  public void setExpiresAt(Instant expiresAt) {
    this.expiresAt = expiresAt;
  }

  public boolean isRevoked() {
    return isRevoked;
  }

  public void setRevoked(boolean revoked) {
    this.isRevoked = revoked;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }

  public void setCreatedAt(Instant createdAt) {
    this.createdAt = createdAt;
  }

  public Instant getUpdatedAt() {
    return updatedAt;
  }

  public void setUpdatedAt(Instant updatedAt) {
    this.updatedAt = updatedAt;
  }

  public Long getVersion() {
    return version;
  }

  public void setVersion(Long version) {
    this.version = version;
  }
}
