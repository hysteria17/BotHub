package dev.bothub.chat.api;

import dev.bothub.bot.api.BotRoutes;

public final class ChatRoutes {
    public static final String MODELS = "/api/v1/chat-models";
    public static final String CURRENT = BotRoutes.DETAIL + "/conversations/current";
    public static final String MESSAGES = CURRENT + "/messages";

    private ChatRoutes() {}
}
