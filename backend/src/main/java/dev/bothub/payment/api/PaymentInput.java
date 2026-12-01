package dev.bothub.payment.api;

import dev.bothub.auth.api.ApiProblem;
import dev.bothub.auth.api.ApiProblem.FieldError;
import dev.bothub.http.CollectionQuery;
import dev.bothub.payment.api.PaymentErrors.InvalidInput;
import dev.bothub.payment.application.BottiePackages;
import dev.bothub.payment.application.BottiePackages.BottiePackage;
import dev.bothub.payment.application.CardFields;
import dev.bothub.text.MessageText;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import tools.jackson.databind.JsonNode;

final class PaymentInput {
    private static final Set<String> CARD =
            Set.of("displayName", "cardNumber", "expirationMonth", "expirationYear", "cvc");
    private static final Set<String> PURCHASE = Set.of("packageId", "paymentCardId");

    private PaymentInput() {}

    static CardFields card(JsonNode body, boolean patch) {
        var errors = objectErrors(body, CARD);
        var fields =
                new CardFields(
                        cardText(body, "displayName", patch, errors),
                        cardText(body, "cardNumber", patch, errors),
                        cardText(body, "expirationMonth", patch, errors),
                        cardText(body, "expirationYear", patch, errors),
                        cardText(body, "cvc", patch, errors));
        requireValid(errors);
        return fields;
    }

    static Purchase purchase(JsonNode body) {
        var errors = objectErrors(body, PURCHASE);
        String packageId = text(body.get("packageId"), "/packageId", errors);
        BottiePackage pack = packageId == null ? null : BottiePackages.find(packageId).orElse(null);
        if (packageId != null && pack == null) {
            errors.add(
                    new FieldError(
                            "/packageId", "invalid_value", "Choose an available Bottie package."));
        }

        String cardId = text(body.get("paymentCardId"), "/paymentCardId", errors);
        long id = 0;
        if (cardId != null) {
            var issue =
                    new FieldError(
                            "/paymentCardId",
                            "invalid_value",
                            "Use a positive decimal payment card ID.");
            try {
                id =
                        CollectionQuery.positiveId(
                                cardId,
                                () -> new InvalidInput(ApiProblem.validation(List.of(issue))));
            } catch (InvalidInput error) {
                errors.add(issue);
            }
        }
        requireValid(errors);
        return new Purchase(pack, id);
    }

    private static List<FieldError> objectErrors(JsonNode body, Set<String> writable) {
        if (!body.isObject()) {
            throw new InvalidInput(
                    ApiProblem.validation(
                            List.of(new FieldError("", "invalid_type", "Provide a JSON object."))));
        }
        var errors = new ArrayList<FieldError>();
        for (String field : body.propertyNames()) {
            if (!writable.contains(field)) {
                errors.add(
                        new FieldError(
                                "/" + field.replace("~", "~0").replace("/", "~1"),
                                "unknown_field",
                                "This field is not writable."));
            }
        }
        return errors;
    }

    private static String cardText(
            JsonNode body, String field, boolean patch, List<FieldError> errors) {
        if (patch && !body.has(field)) {
            return null;
        }
        String pointer = "/" + field;
        String value = text(body.get(field), pointer, errors);
        if (value != null) {
            if (!MessageText.isValidUnicode(value)) {
                errors.add(
                        new FieldError(
                                pointer,
                                "invalid_value",
                                "Provide valid Unicode text without null characters."));
            } else if (MessageText.isBlank(value)) {
                errors.add(new FieldError(pointer, "blank", "Enter a non-blank value."));
            }
        }
        return value;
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

    private static void requireValid(List<FieldError> errors) {
        if (!errors.isEmpty()) {
            throw new InvalidInput(ApiProblem.validation(errors));
        }
    }

    record Purchase(BottiePackage pack, long cardId) {}
}
