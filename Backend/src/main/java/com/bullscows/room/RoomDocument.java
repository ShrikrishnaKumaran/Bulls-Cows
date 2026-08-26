package com.bullscows.room;

import java.time.Instant;
import org.bson.types.ObjectId;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;

/**
 * Maps the existing {@code rooms} collection (Mongoose {@code Room} model).
 *
 * <p>A room is the lobby record for an online match. Live game state is NOT
 * stored here — it lives in the Redis-backed store introduced in Phase 4.
 *
 * <p>The collection carries a <b>TTL index on {@code createdAt} of 3600s</b>,
 * so MongoDB deletes rooms an hour after creation. That index already exists on
 * the cluster and is asserted by {@code MongoIndexParityTest}; it is not
 * re-declared here (see {@code application.yml}).
 *
 * <p>Note the legacy {@code Match} model from the Node codebase is deliberately
 * not ported: the {@code matches} collection does not exist on the cluster and
 * nothing ever wrote to it.
 */
@Document(collection = "rooms")
public class RoomDocument {

  /** Valid values for {@link #status}. */
  public static final String STATUS_WAITING = "waiting";

  public static final String STATUS_ACTIVE = "active";
  public static final String STATUS_COMPLETED = "completed";
  public static final String STATUS_CANCELLED = "cancelled";

  @Id private ObjectId id;

  /** 4-character uppercase join code. Unique. */
  private String roomCode;

  private ObjectId host;

  /** Null until an opponent joins. */
  private ObjectId opponent;

  private String status = STATUS_WAITING;

  /** Best-of format: 1, 3, or 5. */
  private Integer format = 3;

  /** Secret length: 3 or 4. */
  private Integer digits = 4;

  /** {@code easy} or {@code hard} (hard enables the 30s turn timer). */
  private String difficulty = "easy";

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

  public String getRoomCode() {
    return roomCode;
  }

  public void setRoomCode(String roomCode) {
    this.roomCode = roomCode;
  }

  public ObjectId getHost() {
    return host;
  }

  public void setHost(ObjectId host) {
    this.host = host;
  }

  public ObjectId getOpponent() {
    return opponent;
  }

  public void setOpponent(ObjectId opponent) {
    this.opponent = opponent;
  }

  public String getStatus() {
    return status;
  }

  public void setStatus(String status) {
    this.status = status;
  }

  public Integer getFormat() {
    return format;
  }

  public void setFormat(Integer format) {
    this.format = format;
  }

  public Integer getDigits() {
    return digits;
  }

  public void setDigits(Integer digits) {
    this.digits = digits;
  }

  public String getDifficulty() {
    return difficulty;
  }

  public void setDifficulty(String difficulty) {
    this.difficulty = difficulty;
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
