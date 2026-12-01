package dev.bothub.payment.api;

import dev.bothub.auth.application.Account;
import dev.bothub.http.CollectionQuery;
import dev.bothub.payment.api.PaymentErrors.InvalidInput;
import dev.bothub.payment.application.BottiePackages;
import dev.bothub.payment.application.Payments;
import dev.bothub.payment.application.Payments.CardDetails;
import dev.bothub.payment.application.Payments.CardPage;
import dev.bothub.payment.application.Payments.PurchaseResult;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
class PaymentController {
    private final Payments payments;

    PaymentController(Payments payments) {
        this.payments = payments;
    }

    @GetMapping(PaymentRoutes.CARDS)
    CardPage list(@AuthenticationPrincipal Account account, HttpServletRequest request) {
        var query =
                CollectionQuery.parse(
                        request.getParameterMap(),
                        Map.of("id", "id"),
                        "id",
                        () -> new InvalidInput(PaymentErrors.INVALID_QUERY));
        return payments.list(account.id(), query);
    }

    @PostMapping(path = PaymentRoutes.CARDS, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<CardDetails> create(
            @RequestBody JsonNode body, @AuthenticationPrincipal Account account) {
        var result = payments.create(account.id(), PaymentInput.card(body, false));
        return ResponseEntity.created(URI.create(PaymentRoutes.CARDS + "/" + result.id()))
                .body(result);
    }

    @GetMapping(PaymentRoutes.CARD)
    CardDetails get(@PathVariable String paymentCardId, @AuthenticationPrincipal Account account) {
        return payments.get(account.id(), id(paymentCardId));
    }

    @PatchMapping(path = PaymentRoutes.CARD, consumes = "application/merge-patch+json")
    CardDetails edit(
            @PathVariable String paymentCardId,
            @RequestBody JsonNode body,
            @AuthenticationPrincipal Account account) {
        return payments.edit(account.id(), id(paymentCardId), PaymentInput.card(body, true));
    }

    @DeleteMapping(PaymentRoutes.CARD)
    ResponseEntity<Void> delete(
            @PathVariable String paymentCardId, @AuthenticationPrincipal Account account) {
        payments.delete(account.id(), id(paymentCardId));
        return ResponseEntity.noContent().build();
    }

    @GetMapping(PaymentRoutes.PACKAGES)
    BottiePackages.Catalog packages(HttpServletRequest request) {
        if (!request.getParameterMap().isEmpty()) {
            throw new InvalidInput(PaymentErrors.INVALID_QUERY);
        }
        return BottiePackages.catalog();
    }

    @PostMapping(path = PaymentRoutes.PURCHASES, consumes = MediaType.APPLICATION_JSON_VALUE)
    PurchaseResult purchase(@RequestBody JsonNode body, @AuthenticationPrincipal Account account) {
        var input = PaymentInput.purchase(body);
        return payments.purchase(account.id(), input.pack(), input.cardId());
    }

    private static long id(String value) {
        return CollectionQuery.positiveId(value)
                .orElseThrow(() -> new InvalidInput(PaymentErrors.INVALID_CARD_ID));
    }
}
