package dev.bothub.model.domain;

import java.util.List;

public record ModelPageQuery(int page, int pageSize, List<Order> order) {
    public enum Field {
        ID,
        NAME,
        REQUEST_COST
    }

    public record Order(Field field, boolean descending) {}

    public long offset() {
        return (long) page * pageSize;
    }
}
