package dev.bothub.chat.application;

import dev.bothub.chat.application.ChatFailure.Reason;
import dev.bothub.chat.domain.ChatView;
import dev.bothub.model.application.ModelProvider;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Service;

@Service
public class ChatSender {
    private final ChatTransactions transactions;
    private final ModelProvider provider;
    private final Map<Long, AccountSends> activeSends = new ConcurrentHashMap<>();

    ChatSender(ChatTransactions transactions, ModelProvider provider) {
        this.transactions = transactions;
        this.provider = provider;
    }

    public ChatView.SendResult send(long userId, long botId, Long modelId, String content) {
        var account =
                activeSends.compute(
                        userId,
                        (id, current) -> {
                            var sends = current == null ? new AccountSends() : current;
                            if (!sends.bots.add(botId)) {
                                throw new ChatFailure(Reason.SEND_IN_PROGRESS);
                            }
                            return sends;
                        });
        try {
            ChatTransactions.Accepted accepted;
            synchronized (account) {
                accepted =
                        transactions.accept(userId, botId, modelId, content, account.heldBotties);
                account.heldBotties += accepted.cost();
            }
            String reply;
            try {
                reply = provider.complete(accepted.connection(), accepted.context());
            } catch (RuntimeException | Error failure) {
                synchronized (account) {
                    account.heldBotties -= accepted.cost();
                }
                throw failure;
            }
            synchronized (account) {
                try {
                    return transactions.complete(userId, accepted, reply);
                } finally {
                    account.heldBotties -= accepted.cost();
                }
            }
        } finally {
            activeSends.computeIfPresent(
                    userId,
                    (id, sends) -> {
                        sends.bots.remove(botId);
                        return sends.bots.isEmpty() ? null : sends;
                    });
        }
    }

    private static final class AccountSends {
        // Map updates own slot membership. The account monitor owns holds and chat transactions.
        private final Set<Long> bots = new HashSet<>();
        private int heldBotties;
    }
}
