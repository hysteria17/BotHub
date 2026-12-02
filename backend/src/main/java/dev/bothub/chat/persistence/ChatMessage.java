package dev.bothub.chat.persistence;

import dev.bothub.chat.domain.ChatView;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.SourceType;

@Entity
@Table(name = "messages")
public class ChatMessage {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, updatable = false)
    private long conversationId;

    @Column(nullable = false, length = 16, updatable = false)
    private String role;

    @Column(nullable = false, columnDefinition = "text", updatable = false)
    private String content;

    @Column(nullable = true)
    private Long modelId;

    @Column(columnDefinition = "text", updatable = false)
    private String modelName;

    @CreationTimestamp(source = SourceType.DB)
    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    protected ChatMessage() {}

    private ChatMessage(
            long conversationId, String role, String content, Long modelId, String modelName) {
        this.conversationId = conversationId;
        this.role = role;
        this.content = content;
        this.modelId = modelId;
        this.modelName = modelName;
    }

    public static ChatMessage user(long conversationId, String content) {
        return new ChatMessage(conversationId, "user", content, null, null);
    }

    public static ChatMessage assistant(
            long conversationId, String content, Long modelId, String modelName) {
        return new ChatMessage(conversationId, "assistant", content, modelId, modelName);
    }

    public String role() {
        return role;
    }

    public String content() {
        return content;
    }

    public ChatView.Message view() {
        return new ChatView.Message(
                id.toString(),
                role,
                content,
                modelId == null ? null : modelId.toString(),
                modelName,
                createdAt);
    }
}
