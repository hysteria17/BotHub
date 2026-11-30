package dev.bothub.model.api;

import dev.bothub.auth.api.ApiProblem;
import dev.bothub.auth.api.ApiProblem.FieldError;
import dev.bothub.model.domain.ModelSettings;
import dev.bothub.model.domain.ModelSettings.Connection;
import java.math.BigDecimal;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

final class ModelInput {
    private static final Set<String> CONNECTION_FIELDS = Set.of("apiBaseUrl", "apiToken", "name");
    private static final Set<String> SETTINGS_FIELDS =
            Set.of(
                    "apiBaseUrl",
                    "apiToken",
                    "name",
                    "requestCostBotties",
                    "providerName",
                    "description");
    private static final Pattern VISIBLE_ASCII = Pattern.compile("[!-~]*");
    private static final BigDecimal MAX_COST = BigDecimal.valueOf(Integer.MAX_VALUE);

    private final JsonNode body;
    private final List<FieldError> errors = new ArrayList<>();

    private ModelInput(JsonNode body, Set<String> fields) {
        this.body = body;
        if (!body.isObject()) {
            issue("", "invalid_type", "Provide a JSON object.");
            validate();
        }
        body.propertyNames().stream()
                .sorted()
                .filter(name -> !fields.contains(name))
                .forEach(name -> issue(name, "unknown_field", "This field is not supported."));
    }

    static Connection connection(JsonNode body) {
        var input = new ModelInput(body, CONNECTION_FIELDS);
        var connection = input.readConnection(null);
        input.validate();
        return connection;
    }

    static ModelSettings settings(JsonNode body, ModelSettings current) {
        var input = new ModelInput(body, SETTINGS_FIELDS);
        var connection = input.readConnection(current == null ? null : current.connection());
        int cost = input.cost(current);
        String provider =
                input.text("providerName", false, current == null ? null : current.providerName());
        String description =
                input.text("description", false, current == null ? null : current.description());
        input.validate();
        return new ModelSettings(connection, cost, provider, description);
    }

    private Connection readConnection(Connection current) {
        String url =
                text("apiBaseUrl", true, current == null ? null : current.apiBaseUrl().toString());
        URI base = url == null ? null : parseUrl(url);
        String token = text("apiToken", true, current == null ? null : current.apiToken());
        if (token != null && !VISIBLE_ASCII.matcher(token).matches()) {
            issue("apiToken", "invalid_token", "Use only visible ASCII characters.");
        }
        String name = text("name", true, current == null ? null : current.name());
        if (name != null && name.isBlank()) {
            issue("name", "blank", "Enter a model identifier.");
        }
        return new Connection(base, token, name);
    }

    private URI parseUrl(String value) {
        try {
            URI uri = URI.create(value);
            String scheme = uri.getScheme();
            if (("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
                    && uri.getHost() != null
                    && uri.getRawUserInfo() == null
                    && uri.getRawQuery() == null
                    && uri.getRawFragment() == null
                    && uri.getPort() <= 65535
                    && !uri.getRawAuthority().endsWith(":")) {
                return uri;
            }
        } catch (IllegalArgumentException ignored) {
            // Report the same field issue for all invalid URLs.
        }
        issue("apiBaseUrl", "invalid_url", "Enter an absolute HTTP or HTTPS API base URL.");
        return null;
    }

    private int cost(ModelSettings current) {
        String field = "requestCostBotties";
        JsonNode value = body.get(field);
        if (value == null && current != null) {
            return current.requestCostBotties();
        }
        if (value == null || value.isNull()) {
            issue(field, "required", "Enter a request cost.");
        } else if (!value.isNumber() || value.decimalValue().stripTrailingZeros().scale() > 0) {
            issue(field, "invalid_type", "Enter a whole number.");
        } else {
            BigDecimal number = value.decimalValue();
            if (number.signum() >= 0 && number.compareTo(MAX_COST) <= 0) {
                return number.intValueExact();
            }
            issue(field, "out_of_range", "Enter a cost between 0 and 2147483647.");
        }
        return 0;
    }

    private String text(String field, boolean required, String previous) {
        JsonNode value = body.get(field);
        if (value == null && previous != null) {
            return previous;
        }
        if (value == null || value.isNull()) {
            if (required) {
                issue(field, "required", "This field is required.");
            }
        } else if (!value.isString()) {
            issue(field, "invalid_type", "Enter a string.");
        } else {
            return value.asString();
        }
        return null;
    }

    private void issue(String field, String code, String message) {
        String pointer =
                field.isEmpty() && !body.isObject()
                        ? ""
                        : "/" + field.replace("~", "~0").replace("/", "~1");
        errors.add(new FieldError(pointer, code, message));
    }

    private void validate() {
        if (!errors.isEmpty()) {
            throw new ModelApiException(ApiProblem.validation(errors));
        }
    }
}
