package dev.bothub.payment.application;

import java.util.List;
import java.util.Optional;

public final class BottiePackages {
    private static final List<BottiePackage> PACKAGES =
            List.of(
                    new BottiePackage("botties-200", 200, new Price(500, "USD")),
                    new BottiePackage("botties-500", 500, new Price(1000, "USD")),
                    new BottiePackage("botties-1000", 1000, new Price(2000, "USD")));

    private BottiePackages() {}

    public static Catalog catalog() {
        return new Catalog(PACKAGES);
    }

    public static Optional<BottiePackage> find(String id) {
        return PACKAGES.stream().filter(pack -> pack.id().equals(id)).findFirst();
    }

    public record Catalog(List<BottiePackage> items) {}

    public record BottiePackage(String id, int bottiesAmount, Price price) {}

    public record Price(int amountMinor, String currency) {}
}
