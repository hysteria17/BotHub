package dev.bothub.bot.domain;

import java.util.List;

public record BotPageQuery(int page, int pageSize, List<Order> order) {
    public enum Field {
        ID,
        NAME
    }

    public record Order(Field field, boolean descending) {}

    public long offset() {
        return (long) page * pageSize;
    }
}
