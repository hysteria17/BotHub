package dev.bothub.model.application;

public class ModelOperationException extends RuntimeException {
    public enum Failure {
        NOT_FOUND,
        NAME_CONFLICT,
        PROVIDER_ERROR,
        PROVIDER_TIMEOUT
    }

    private final Failure failure;

    public ModelOperationException(Failure failure) {
        this.failure = failure;
    }

    public Failure failure() {
        return failure;
    }
}
