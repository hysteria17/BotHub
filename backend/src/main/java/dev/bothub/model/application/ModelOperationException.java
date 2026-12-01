package dev.bothub.model.application;

public class ModelOperationException extends RuntimeException {
    public enum Failure {
        NOT_FOUND("model_not_found"),
        NAME_CONFLICT("model_name_already_exists"),
        PROVIDER_ERROR("model_provider_error"),
        PROVIDER_TIMEOUT("model_provider_timeout");

        private final String code;

        Failure(String code) {
            this.code = code;
        }

        public String code() {
            return code;
        }
    }

    private final Failure failure;

    public ModelOperationException(Failure failure) {
        this.failure = failure;
    }

    public Failure failure() {
        return failure;
    }
}
