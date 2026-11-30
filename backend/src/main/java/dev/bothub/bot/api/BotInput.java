package dev.bothub.bot.api;

import dev.bothub.auth.api.ApiProblem;
import dev.bothub.auth.api.ApiProblem.FieldError;
import dev.bothub.bot.api.BotErrors.InvalidInput;
import dev.bothub.bot.domain.BotSettings;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

final class BotInput {
    private static final Set<String> CREATE_FIELDS =
            Set.of("name", "description", "metaPrompt", "type", "greetingMessage");
    private static final Set<String> TYPES = Set.of("Entertainment", "Professional");
    private static final Pattern NON_BLANK =
            Pattern.compile("[^\\s\\p{Zs}\\x{2028}\\x{2029}\\x{FEFF}]");

    private BotInput() {}

    static BotSettings settings(JsonNode body, BotSettings current) {
        if (!body.isObject()) {
            throw new InvalidInput(
                    ApiProblem.validation(
                            List.of(new FieldError("", "invalid_type", "Provide a JSON object."))));
        }

        var errors = new ArrayList<FieldError>();
        boolean patch = current != null;
        for (String field : body.propertyNames()) {
            if (!CREATE_FIELDS.contains(field) && !(patch && field.equals("published"))) {
                errors.add(
                        new FieldError(
                                "/" + field.replace("~", "~0").replace("/", "~1"),
                                "unknown_field",
                                "This field is not writable."));
            }
        }

        String name = text(body, "name", patch ? current.name() : null, patch, false, 100, errors);
        if (name != null && !NON_BLANK.matcher(name).find()) {
            errors.add(new FieldError("/name", "blank", "Enter a bot name."));
        }
        String description =
                text(
                        body,
                        "description",
                        patch ? current.description() : null,
                        patch,
                        false,
                        2000,
                        errors);
        String metaPrompt =
                text(
                        body,
                        "metaPrompt",
                        patch ? current.metaPrompt() : null,
                        patch,
                        false,
                        10000,
                        errors);
        String type = text(body, "type", patch ? current.type() : null, patch, false, 0, errors);
        if (type != null && !TYPES.contains(type)) {
            errors.add(
                    new FieldError(
                            "/type", "invalid_value", "Choose Entertainment or Professional."));
        }
        String greeting =
                text(
                        body,
                        "greetingMessage",
                        patch ? current.greetingMessage() : null,
                        patch,
                        true,
                        0,
                        errors);
        boolean published = patch && current.published();
        if (patch && body.has("published")) {
            if (body.get("published").isBoolean()) {
                published = body.get("published").asBoolean();
            } else {
                errors.add(
                        body.get("published").isNull()
                                ? required("/published")
                                : new FieldError(
                                        "/published", "invalid_type", "Provide a boolean."));
            }
        }
        if (!errors.isEmpty()) {
            throw new InvalidInput(ApiProblem.validation(errors));
        }
        return new BotSettings(name, description, metaPrompt, type, greeting, published);
    }

    private static String text(
            JsonNode body,
            String field,
            String previous,
            boolean patch,
            boolean nullable,
            int maxLength,
            List<FieldError> errors) {
        JsonNode value = body.get(field);
        String pointer = "/" + field;
        if (value == null) {
            if (!patch && !nullable) {
                errors.add(required(pointer));
            }
            return previous;
        }
        if (value.isNull()) {
            if (!nullable) {
                errors.add(required(pointer));
            }
            return null;
        }
        if (!value.isString()) {
            errors.add(new FieldError(pointer, "invalid_type", "Provide a text value."));
            return null;
        }
        String text = value.asString();
        if (text.codePoints().anyMatch(cp -> cp == 0 || cp >= 0xD800 && cp <= 0xDFFF)) {
            errors.add(
                    new FieldError(
                            pointer,
                            "invalid_value",
                            "Provide valid Unicode text without null characters."));
        } else if (maxLength > 0 && text.codePointCount(0, text.length()) > maxLength) {
            errors.add(
                    new FieldError(
                            pointer, "too_long", "Use at most " + maxLength + " characters."));
        }
        return text;
    }

    private static FieldError required(String pointer) {
        return new FieldError(pointer, "required", "This field is required.");
    }
}
