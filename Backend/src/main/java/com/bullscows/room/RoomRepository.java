package com.bullscows.room;

import java.util.Optional;
import org.bson.types.ObjectId;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

/** Repository for the {@code rooms} collection, mirroring {@code roomService.js}. */
@Repository
public interface RoomRepository extends MongoRepository<RoomDocument, ObjectId> {

  Optional<RoomDocument> findByRoomCode(String roomCode);

  boolean existsByRoomCode(String roomCode);

  void deleteByRoomCode(String roomCode);
}
