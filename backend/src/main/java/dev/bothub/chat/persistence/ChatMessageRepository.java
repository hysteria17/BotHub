package dev.bothub.chat.persistence;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ChatMessageRepository extends JpaRepository<ChatMessage, Long> {
    List<ChatMessage> findByConversationIdOrderById(long conversationId);

    @Query(
            value =
                    """
            SELECT * FROM {h-schema}messages
            WHERE conversation_id = :conversationId ORDER BY id
            LIMIT :limit OFFSET :offset
            """,
            nativeQuery = true)
    List<ChatMessage> findPage(long conversationId, int limit, long offset);
}
