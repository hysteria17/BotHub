package dev.bothub.bot.api;

public final class BotRoutes {
    public static final String COLLECTION = "/api/v1/bots";
    public static final String DETAIL = COLLECTION + "/{botId}";

    private BotRoutes() {}
}
