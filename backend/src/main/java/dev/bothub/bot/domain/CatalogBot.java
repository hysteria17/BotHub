package dev.bothub.bot.domain;

import java.util.List;

public record CatalogBot(String id, String name, String description, String author) {
    public record Card(String id, String name, String description) {}

    public record Page(List<Card> items, int page, int pageSize, boolean hasNext, String q) {}
}
