package dev.bothub.chat.application;

import dev.bothub.auth.persistence.User;
import dev.bothub.auth.persistence.UserRepository;
import dev.bothub.bot.persistence.BotRepository;
import dev.bothub.chat.application.ChatFailure.Reason;
import dev.bothub.chat.domain.ChatView;
import dev.bothub.chat.persistence.ChatMessage;
import dev.bothub.chat.persistence.ChatMessageRepository;
import dev.bothub.chat.persistence.Conversation;
import dev.bothub.chat.persistence.ConversationRepository;
import dev.bothub.http.CollectionQuery;
import dev.bothub.model.application.ModelProvider.Message;
import dev.bothub.model.domain.ModelSettings.Connection;
import dev.bothub.model.persistence.ModelRepository;
import java.util.ArrayList;
import java.util.List;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ChatTransactions {
    private final UserRepository users;
    private final BotRepository bots;
    private final ModelRepository models;
    private final ConversationRepository conversations;
    private final ChatMessageRepository messages;

    ChatTransactions(
            UserRepository users,
            BotRepository bots,
            ModelRepository models,
            ConversationRepository conversations,
            ChatMessageRepository messages) {
        this.users = users;
        this.bots = bots;
        this.models = models;
        this.conversations = conversations;
        this.messages = messages;
    }

    @Transactional(readOnly = true)
    public ChatView.Page<ChatView.ModelOption> models(CollectionQuery<?> query) {
        var rows = models.findChatPage(query.pageSize() + 1, query.offset());
        return page(
                rows.stream()
                        .map(
                                row ->
                                        new ChatView.ModelOption(
                                                row.getId().toString(),
                                                row.getName(),
                                                row.getRequestCostBotties()))
                        .toList(),
                query);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ChatView.History history(long userId, long botId, CollectionQuery<?> query) {
        if (!bots.existsByIdAndPublishedTrue(botId)) {
            throw new ChatFailure(Reason.BOT_NOT_FOUND);
        }
        var conversation = conversations.findByUserIdAndBotId(userId, botId).orElse(null);
        if (conversation == null) {
            return new ChatView.History(null, page(List.of(), query));
        }
        var rows = messages.findPage(conversation.id(), query.pageSize() + 1, query.offset());
        return new ChatView.History(
                conversation.view(), page(rows.stream().map(ChatMessage::view).toList(), query));
    }

    @Transactional
    public Accepted accept(long userId, long botId, Long modelId, String content, int heldBotties) {
        var user = lockAccount(userId);
        if (user.isBlocked()) {
            throw new AccessDeniedException("Access is denied.");
        }
        var bot = bots.lockForChat(botId).orElseThrow(() -> new ChatFailure(Reason.BOT_NOT_FOUND));
        var settings = bot.settings();
        if (!settings.published()) {
            throw new ChatFailure(Reason.BOT_NOT_FOUND);
        }

        var stored = conversations.findByUserIdAndBotId(userId, botId);
        var effectiveId =
                modelId == null ? stored.map(Conversation::modelId).orElse(null) : modelId;
        if (effectiveId == null) {
            throw new ChatFailure(Reason.MODEL_SELECTION_REQUIRED);
        }
        var model =
                models.lockForChat(effectiveId)
                        .orElseThrow(
                                () ->
                                        new ChatFailure(
                                                modelId == null
                                                        ? Reason.MODEL_SELECTION_REQUIRED
                                                        : Reason.MODEL_UNAVAILABLE));

        var modelSettings = model.settings();
        int cost = modelSettings.requestCostBotties();
        if (cost > user.getBottiesBalance() - heldBotties) {
            throw new ChatFailure(Reason.INSUFFICIENT_BOTTIES);
        }

        var conversation = stored.orElseGet(() -> new Conversation(userId, botId));
        conversation.selectModel(effectiveId);
        if (stored.isEmpty()) {
            conversations.save(conversation);
        }

        var context = new ArrayList<Message>();
        context.add(new Message("system", settings.metaPrompt()));
        for (var prior : messages.findByConversationIdOrderById(conversation.id())) {
            context.add(new Message(prior.role(), prior.content()));
        }
        var userMessage = messages.save(ChatMessage.user(conversation.id(), content)).view();
        context.add(new Message("user", content));
        return new Accepted(
                botId,
                conversation.id(),
                effectiveId,
                cost,
                modelSettings.connection(),
                List.copyOf(context),
                userMessage);
    }

    @Transactional
    public ChatView.SendResult complete(long userId, Accepted accepted, String reply) {
        // Keep the same account, bot, and model lock order as acceptance.
        var user = lockAccount(userId);
        bots.lockForChat(accepted.botId()).orElseThrow(() -> new ChatFailure(Reason.BOT_NOT_FOUND));
        Long modelId =
                models.lockForChat(accepted.modelId()).isPresent() ? accepted.modelId() : null;
        var conversation =
                conversations
                        .lockById(accepted.conversationId())
                        .orElseThrow(() -> new ChatFailure(Reason.BOT_NOT_FOUND));
        var assistant =
                messages.save(
                        ChatMessage.assistant(
                                conversation.id(), reply, modelId, accepted.connection().name()));
        if (accepted.cost() > 0) {
            user.spendBotties(accepted.cost());
        }
        return new ChatView.SendResult(
                conversation.view(),
                accepted.userMessage(),
                assistant.view(),
                accepted.cost(),
                user.getBottiesBalance());
    }

    private User lockAccount(long userId) {
        return users.lockById(userId)
                .orElseThrow(
                        () ->
                                new AuthenticationCredentialsNotFoundException(
                                        "Sign in to continue."));
    }

    private static <T> ChatView.Page<T> page(List<T> rows, CollectionQuery<?> query) {
        return new ChatView.Page<>(
                rows.stream().limit(query.pageSize()).toList(),
                query.page(),
                query.pageSize(),
                rows.size() > query.pageSize());
    }

    record Accepted(
            long botId,
            long conversationId,
            long modelId,
            int cost,
            Connection connection,
            List<Message> context,
            ChatView.Message userMessage) {}
}
