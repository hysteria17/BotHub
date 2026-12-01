package dev.bothub.payment.api;

public final class PaymentRoutes {
    public static final String CARDS = "/api/v1/payment-cards";
    public static final String CARD = CARDS + "/{paymentCardId}";
    public static final String PACKAGES = "/api/v1/bottie-packages";
    public static final String PURCHASES = "/api/v1/bottie-purchases";

    private PaymentRoutes() {}
}
