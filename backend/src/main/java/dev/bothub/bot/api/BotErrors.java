package dev.bothub.bot.api;

import dev.bothub.auth.api.ApiProblem;
import dev.bothub.bot.application.BotOperationException;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@Order(0)
@RestControllerAdvice(assignableTypes = {BotController.class, CatalogController.class})
class BotErrors {
    static final ApiProblem INVALID_QUERY =
            ApiProblem.problem(
                    400,
                    "invalid_query_parameter",
                    "Invalid query parameter",
                    "Use supported query parameters and values.");
    static final ApiProblem INVALID_ID =
            ApiProblem.problem(
                    400, "invalid_bot_id", "Invalid bot ID", "Use a positive decimal bot ID.");

    @ExceptionHandler(InvalidInput.class)
    ResponseEntity<ApiProblem> invalidInput(InvalidInput error) {
        return error.problem.toResponse();
    }

    @ExceptionHandler(BotOperationException.class)
    ResponseEntity<ApiProblem> operationFailed(BotOperationException error) {
        ApiProblem problem =
                switch (error.failure()) {
                    case NOT_FOUND ->
                            ApiProblem.problem(
                                    404,
                                    "bot_not_found",
                                    "Bot not found",
                                    "The requested bot is unavailable.");
                    case NAME_CONFLICT ->
                            ApiProblem.problem(
                                    409,
                                    "bot_name_already_exists",
                                    "Bot name already exists",
                                    "Choose a different bot name.");
                };
        return problem.toResponse();
    }

    static class InvalidInput extends RuntimeException {
        private final ApiProblem problem;

        InvalidInput(ApiProblem problem) {
            this.problem = problem;
        }
    }
}
