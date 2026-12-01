package dev.bothub.payment.application;

import dev.bothub.auth.persistence.UserRepository;
import dev.bothub.http.CollectionQuery;
import dev.bothub.payment.application.BottiePackages.BottiePackage;
import dev.bothub.payment.persistence.PaymentCard;
import dev.bothub.payment.persistence.PaymentCardRepository;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class Payments {
    private static final Pattern LAST_FOUR = Pattern.compile("[0-9]{4}\\z");

    private final PaymentCardRepository cards;
    private final UserRepository users;

    Payments(PaymentCardRepository cards, UserRepository users) {
        this.cards = cards;
        this.users = users;
    }

    @Transactional(readOnly = true)
    public CardPage list(long userId, CollectionQuery<String> query) {
        var rows =
                cards.findOwnedPage(
                        userId,
                        query.order().getFirst().descending(),
                        query.pageSize() + 1,
                        query.offset());
        var items =
                rows.stream()
                        .limit(query.pageSize())
                        .map(
                                row ->
                                        new CardSummary(
                                                Long.toString(row.getId()),
                                                row.getDisplayName(),
                                                mask(row.getCardNumber())))
                        .toList();
        return new CardPage(items, query.page(), query.pageSize(), rows.size() > query.pageSize());
    }

    @Transactional(readOnly = true)
    public CardDetails get(long userId, long id) {
        return details(cards.findByUserIdAndId(userId, id).orElseThrow(Payments::cardNotFound));
    }

    @Transactional
    public CardDetails create(long userId, CardFields fields) {
        return details(cards.save(new PaymentCard(userId, fields)));
    }

    @Transactional
    public CardDetails edit(long userId, long id, CardFields patch) {
        var card = lockOwned(userId, id);
        card.apply(patch);
        return details(card);
    }

    @Transactional
    public void delete(long userId, long id) {
        cards.delete(lockOwned(userId, id));
    }

    @Transactional
    public PurchaseResult purchase(long userId, BottiePackage pack, long cardId) {
        var user =
                users.lockById(userId)
                        .orElseThrow(
                                () ->
                                        new AuthenticationCredentialsNotFoundException(
                                                "Account unavailable."));
        if (user.isBlocked()) {
            throw new AccessDeniedException("Account is blocked.");
        }
        lockOwned(userId, cardId);
        try {
            user.creditBotties(pack.bottiesAmount());
        } catch (ArithmeticException error) {
            throw new PaymentFailure(PaymentFailure.Reason.BALANCE_OVERFLOW);
        }
        return new PurchaseResult(pack.bottiesAmount(), user.getBottiesBalance());
    }

    private PaymentCard lockOwned(long userId, long id) {
        return cards.lockOwned(userId, id).orElseThrow(Payments::cardNotFound);
    }

    private static PaymentFailure cardNotFound() {
        return new PaymentFailure(PaymentFailure.Reason.CARD_NOT_FOUND);
    }

    private static CardDetails details(PaymentCard card) {
        return new CardDetails(
                Long.toString(card.getId()),
                card.getDisplayName(),
                mask(card.getCardNumber()),
                card.getExpirationMonth(),
                card.getExpirationYear());
    }

    private static String mask(String cardNumber) {
        var suffix = LAST_FOUR.matcher(cardNumber);
        return cardNumber.length() > 4 && suffix.find() ? "****" + suffix.group() : "****";
    }

    public record CardSummary(String id, String displayName, String maskedCardNumber) {}

    public record CardDetails(
            String id,
            String displayName,
            String maskedCardNumber,
            String expirationMonth,
            String expirationYear) {}

    public record CardPage(List<CardSummary> items, int page, int pageSize, boolean hasNext) {}

    public record PurchaseResult(int creditedBotties, int bottiesBalance) {}
}
