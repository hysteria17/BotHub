package dev.bothub.bot.api;

public final class CatalogRoutes {
    public static final String COLLECTION = "/api/v1/catalog/bots";
    public static final String DETAIL = COLLECTION + "/{botId}";

    private CatalogRoutes() {}
}
