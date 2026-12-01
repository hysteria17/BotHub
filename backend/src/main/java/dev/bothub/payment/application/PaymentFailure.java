package dev.bothub.payment.application;

public final class PaymentFailure extends RuntimeException {
    public enum Reason {
        CARD_NOT_FOUND,
        BALANCE_OVERFLOW
    }

    private final Reason reason;

    PaymentFailure(Reason reason) {
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
