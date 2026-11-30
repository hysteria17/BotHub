package dev.bothub.model.domain;

public record ModelDetails(
        String id,
        String apiBaseUrl,
        String name,
        int requestCostBotties,
        String providerName,
        String description,
        boolean hasApiToken) {

    public static ModelDetails from(long id, ModelSettings settings) {
        var connection = settings.connection();
        return new ModelDetails(
                Long.toString(id),
                connection.apiBaseUrl().toString(),
                connection.name(),
                settings.requestCostBotties(),
                settings.providerName(),
                settings.description(),
                !connection.apiToken().isEmpty());
    }
}
