package dev.bothub.payment.persistence;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface PaymentCardRepository extends JpaRepository<PaymentCard, Long> {
    Optional<PaymentCard> findByUserIdAndId(long userId, long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from PaymentCard c where c.userId = :userId and c.id = :id")
    Optional<PaymentCard> lockOwned(long userId, long id);

    @Query(
            value =
                    """
            SELECT c.id AS id, c.display_name AS "displayName", c.card_number AS "cardNumber"
            FROM {h-schema}payment_cards c WHERE c.user_id = :userId
            ORDER BY CASE WHEN :descending THEN c.id END DESC,
                     CASE WHEN NOT :descending THEN c.id END ASC
            LIMIT :limit OFFSET :offset
            """,
            nativeQuery = true)
    List<CardRow> findOwnedPage(long userId, boolean descending, int limit, long offset);

    interface CardRow {
        long getId();

        String getDisplayName();

        String getCardNumber();
    }
}
