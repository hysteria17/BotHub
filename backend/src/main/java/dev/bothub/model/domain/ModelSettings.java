package dev.bothub.model.domain;

import java.net.URI;

public record ModelSettings(
        Connection connection, int requestCostBotties, String providerName, String description) {

    public record Connection(URI apiBaseUrl, String apiToken, String name) {}
}
