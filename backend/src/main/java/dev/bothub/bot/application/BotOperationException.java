package dev.bothub.bot.application;

public class BotOperationException extends RuntimeException {
    public enum Failure {
        NOT_FOUND,
        NAME_CONFLICT
    }

    private final Failure failure;

    BotOperationException(Failure failure) {
        this.failure = failure;
    }

    public Failure failure() {
        return failure;
    }
}
