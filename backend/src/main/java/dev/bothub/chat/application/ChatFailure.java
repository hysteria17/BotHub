package dev.bothub.chat.application;

public final class ChatFailure extends RuntimeException {
    public enum Reason {
        BOT_NOT_FOUND,
        SEND_IN_PROGRESS,
        MODEL_SELECTION_REQUIRED,
        MODEL_UNAVAILABLE
    }

    private final Reason reason;

    ChatFailure(Reason reason) {
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
