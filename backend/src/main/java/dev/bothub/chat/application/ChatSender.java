package dev.bothub.chat.application;

import dev.bothub.chat.application.ChatFailure.Reason;
import dev.bothub.chat.domain.ChatView;
import dev.bothub.model.application.ModelProvider;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Service;

@Service
public class ChatSender {
    private final ChatTransactions transactions;
    private final ModelProvider provider;
    private final Set<ChatKey> activeSends = ConcurrentHashMap.newKeySet();

    ChatSender(ChatTransactions transactions, ModelProvider provider) {
        this.transactions = transactions;
        this.provider = provider;
    }

    public ChatView.SendResult send(long userId, long botId, Long modelId, String content) {
        var key = new ChatKey(userId, botId);
        if (!activeSends.add(key)) {
            throw new ChatFailure(Reason.SEND_IN_PROGRESS);
        }
        try {
            var accepted = transactions.accept(userId, botId, modelId, content);
            var reply = provider.complete(accepted.connection(), accepted.context());
            return transactions.complete(accepted, reply);
        } finally {
            activeSends.remove(key);
        }
    }

    private record ChatKey(long userId, long botId) {}
}
