package dev.bothub.chat.api;

import dev.bothub.auth.application.Account;
import dev.bothub.chat.api.ChatErrors.InvalidInput;
import dev.bothub.chat.application.ChatSender;
import dev.bothub.chat.application.ChatTransactions;
import dev.bothub.chat.domain.ChatView;
import dev.bothub.http.CollectionQuery;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
class ChatController {
    private final ChatTransactions chats;
    private final ChatSender sender;

    ChatController(ChatTransactions chats, ChatSender sender) {
        this.chats = chats;
        this.sender = sender;
    }

    @GetMapping(ChatRoutes.MODELS)
    ChatView.Page<ChatView.ModelOption> models(HttpServletRequest request) {
        return chats.models(page(request));
    }

    @GetMapping(ChatRoutes.CURRENT)
    ChatView.History history(
            @PathVariable String botId,
            @AuthenticationPrincipal Account account,
            HttpServletRequest request) {
        return chats.history(account.id(), id(botId), page(request));
    }

    @PostMapping(path = ChatRoutes.MESSAGES, consumes = MediaType.APPLICATION_JSON_VALUE)
    ChatView.SendResult send(
            @PathVariable String botId,
            @RequestBody JsonNode body,
            @AuthenticationPrincipal Account account,
            HttpServletRequest request) {
        long bot = id(botId);
        if (!request.getParameterMap().isEmpty()) {
            throw new InvalidInput(ChatErrors.INVALID_QUERY);
        }
        var input = ChatInput.parse(body);
        return sender.send(account.id(), bot, input.modelId(), input.content());
    }

    private static long id(String value) {
        return CollectionQuery.positiveId(value)
                .orElseThrow(() -> new InvalidInput(ChatErrors.INVALID_BOT_ID));
    }

    private static CollectionQuery<String> page(HttpServletRequest request) {
        return CollectionQuery.parse(
                request.getParameterMap(),
                Map.of(),
                "id",
                () -> new InvalidInput(ChatErrors.INVALID_QUERY));
    }
}
