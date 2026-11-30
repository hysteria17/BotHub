package dev.bothub.model.api;

import dev.bothub.auth.api.ApiProblem;

class ModelApiException extends RuntimeException {
    static final ApiProblem INVALID_QUERY =
            ApiProblem.problem(
                    400,
                    "invalid_query_parameter",
                    "Invalid query parameter",
                    "Use supported query parameters and values.");
    static final ApiProblem INVALID_ID =
            ApiProblem.problem(
                    400,
                    "invalid_model_id",
                    "Invalid model ID",
                    "Use a positive decimal model ID.");

    private final ApiProblem problem;

    ModelApiException(ApiProblem problem) {
        this.problem = problem;
    }

    ApiProblem problem() {
        return problem;
    }
}
