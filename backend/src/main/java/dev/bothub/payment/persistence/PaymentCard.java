package dev.bothub.payment.persistence;

import dev.bothub.payment.application.CardFields;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "payment_cards")
public class PaymentCard {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, updatable = false)
    private long userId;

    @Column(nullable = false, columnDefinition = "text")
    private String displayName;

    @Column(nullable = false, columnDefinition = "text")
    private String cardNumber;

    @Column(nullable = false, columnDefinition = "text")
    private String expirationMonth;

    @Column(nullable = false, columnDefinition = "text")
    private String expirationYear;

    @Column(nullable = false, columnDefinition = "text")
    private String cvc;

    protected PaymentCard() {}

    public PaymentCard(long userId, CardFields fields) {
        this.userId = userId;
        apply(fields);
    }

    public void apply(CardFields patch) {
        if (patch.displayName() != null) {
            displayName = patch.displayName();
        }
        if (patch.cardNumber() != null) {
            cardNumber = patch.cardNumber();
        }
        if (patch.expirationMonth() != null) {
            expirationMonth = patch.expirationMonth();
        }
        if (patch.expirationYear() != null) {
            expirationYear = patch.expirationYear();
        }
        if (patch.cvc() != null) {
            cvc = patch.cvc();
        }
    }

    public long getId() {
        return id;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getCardNumber() {
        return cardNumber;
    }

    public String getExpirationMonth() {
        return expirationMonth;
    }

    public String getExpirationYear() {
        return expirationYear;
    }
}
