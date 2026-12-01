package dev.bothub.bot.persistence;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface BotRepository extends JpaRepository<Bot, Long>, BotPages {
    String MANAGED_BOT =
            "select b from Bot b where b.id = :id and (:ownerId is null or b.ownerId = :ownerId)";

    boolean existsByIdAndPublishedTrue(long id);

    @Query(MANAGED_BOT)
    Optional<Bot> findManaged(long id, Long ownerId);

    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select b from Bot b where b.id = :id")
    Optional<Bot> lockForChat(long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(MANAGED_BOT)
    Optional<Bot> lockManaged(long id, Long ownerId);
}
