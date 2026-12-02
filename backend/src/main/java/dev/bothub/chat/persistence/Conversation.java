package dev.bothub.chat.persistence;

import dev.bothub.chat.domain.ChatView;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "conversations")
public class Conversation {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, updatable = false)
    private long userId;

    @Column(nullable = false, updatable = false)
    private long botId;

    @Column(nullable = true)
    private Long modelId;

    protected Conversation() {}

    public Conversation(long userId, long botId) {
        this.userId = userId;
        this.botId = botId;
    }

    public long id() {
        return id;
    }

    public Long modelId() {
        return modelId;
    }

    public void selectModel(long selectedModelId) {
        modelId = selectedModelId;
    }

    public ChatView.Conversation view() {
        return new ChatView.Conversation(
                id.toString(), Long.toString(botId), modelId == null ? null : modelId.toString());
    }
}
