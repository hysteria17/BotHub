package dev.bothub.chat.api;

import dev.bothub.auth.api.ApiProblem;
import dev.bothub.auth.api.ApiProblem.FieldError;
import dev.bothub.chat.api.ChatErrors.InvalidInput;
import dev.bothub.http.CollectionQuery;
import dev.bothub.text.MessageText;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import tools.jackson.databind.JsonNode;

record ChatInput(String content, Long modelId) {
    private static final Set<String> FIELDS = Set.of("content", "modelId");

    static ChatInput parse(JsonNode body) {
        if (!body.isObject()) {
            throw new InvalidInput(
                    ApiProblem.validation(
                            List.of(new FieldError("", "invalid_type", "Provide a JSON object."))));
        }

        var errors = new ArrayList<FieldError>();
        for (String field : body.propertyNames()) {
            if (!FIELDS.contains(field)) {
                errors.add(
                        new FieldError(
                                "/" + field.replace("~", "~0").replace("/", "~1"),
                                "unknown_field",
                                "This field is not writable."));
            }
        }

        String content = text(body.get("content"), "/content", errors);
        if (content != null) {
            if (!MessageText.isValidUnicode(content)) {
                errors.add(
                        new FieldError(
                                "/content",
                                "invalid_value",
                                "Provide valid Unicode text without null characters."));
            } else if (MessageText.isBlank(content)) {
                errors.add(new FieldError("/content", "blank", "Enter a message."));
            }
        }

        Long modelId = null;
        if (body.has("modelId")) {
            String model = text(body.get("modelId"), "/modelId", errors);
            if (model != null) {
                var issue =
                        new FieldError(
                                "/modelId", "invalid_value", "Use a positive decimal model ID.");
                try {
                    modelId =
                            CollectionQuery.positiveId(
                                    model,
                                    () -> new InvalidInput(ApiProblem.validation(List.of(issue))));
                } catch (InvalidInput error) {
                    errors.add(issue);
                }
            }
        }

        if (!errors.isEmpty()) {
            throw new InvalidInput(ApiProblem.validation(errors));
        }
        return new ChatInput(content, modelId);
    }

    private static String text(JsonNode node, String pointer, List<FieldError> errors) {
        if (node == null || node.isNull()) {
            errors.add(new FieldError(pointer, "required", "This field is required."));
        } else if (!node.isString()) {
            errors.add(new FieldError(pointer, "invalid_type", "Provide a text value."));
        } else {
            return node.asString();
        }
        return null;
    }
}
