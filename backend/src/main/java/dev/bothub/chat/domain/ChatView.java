package dev.bothub.chat.domain;

import java.time.Instant;
import java.util.List;

public final class ChatView {
    private ChatView() {}

    public record ModelOption(String id, String name, int requestCostBotties) {}

    public record Conversation(String id, String botId, String modelId) {}

    public record Message(
            String id,
            String role,
            String content,
            String modelId,
            String modelName,
            Instant createdAt) {}

    public record Page<T>(List<T> items, int page, int pageSize, boolean hasNext) {}

    public record History(Conversation conversation, Page<Message> messages) {}

    public record SendResult(
            Conversation conversation,
            Message userMessage,
            Message assistantMessage,
            int chargedBotties,
            int bottiesBalance) {}
}
