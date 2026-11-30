package dev.bothub.model.persistence;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface ModelRepository extends JpaRepository<Model, Long>, ModelPages {
    interface ChatOption {
        Long getId();

        String getName();

        int getRequestCostBotties();
    }

    @Query(
            value =
                    """
                    SELECT id, name, request_cost_botties AS "requestCostBotties"
                    FROM {h-schema}models ORDER BY id LIMIT :limit OFFSET :offset
                    """,
            nativeQuery = true)
    List<ChatOption> findChatPage(int limit, long offset);

    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select m from Model m where m.id = :id")
    Optional<Model> lockForChat(long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from Model m where m.id = :id")
    Optional<Model> lockById(long id);
}
