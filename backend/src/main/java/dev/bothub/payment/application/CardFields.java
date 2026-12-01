package dev.bothub.payment.application;

public record CardFields(
        String displayName,
        String cardNumber,
        String expirationMonth,
        String expirationYear,
        String cvc) {
    @Override
    public String toString() {
        return "CardFields[redacted]";
    }
}
