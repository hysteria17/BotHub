package dev.bothub.chat.api;

import dev.bothub.auth.api.ApiProblem;
import dev.bothub.chat.application.ChatFailure;
import dev.bothub.model.application.ModelOperationException;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@Order(0)
@RestControllerAdvice(assignableTypes = ChatController.class)
class ChatErrors {
    static final ApiProblem INVALID_QUERY =
            ApiProblem.problem(
                    400,
                    "invalid_query_parameter",
                    "Invalid query parameter",
                    "Use supported query parameters and values.");
    static final ApiProblem INVALID_BOT_ID =
            ApiProblem.problem(
                    400, "invalid_bot_id", "Invalid bot ID", "Use a positive decimal bot ID.");

    @ExceptionHandler(InvalidInput.class)
    ResponseEntity<ApiProblem> invalidInput(InvalidInput error) {
        return error.problem.toResponse();
    }

    @ExceptionHandler(ChatFailure.class)
    ResponseEntity<ApiProblem> operationFailed(ChatFailure error) {
        return (switch (error.reason()) {
                    case BOT_NOT_FOUND ->
                            ApiProblem.problem(
                                    404,
                                    "bot_not_found",
                                    "Bot not found",
                                    "The requested bot is unavailable.");
                    case SEND_IN_PROGRESS ->
                            ApiProblem.problem(
                                    409,
                                    "chat_send_in_progress",
                                    "Chat send in progress",
                                    "A message is already being sent in this conversation.");
                    case MODEL_SELECTION_REQUIRED ->
                            ApiProblem.problem(
                                    409,
                                    "model_selection_required",
                                    "Model selection required",
                                    "Choose an available model before sending.");
                    case MODEL_UNAVAILABLE ->
                            ApiProblem.problem(
                                    409,
                                    "model_unavailable",
                                    "Model unavailable",
                                    "The selected model is no longer available.");
                    case INSUFFICIENT_BOTTIES ->
                            ApiProblem.problem(
                                    409,
                                    "insufficient_botties",
                                    "Insufficient Botties",
                                    "There are not enough Botties available for the selected model.");
                })
                .toResponse();
    }

    @ExceptionHandler(ModelOperationException.class)
    ResponseEntity<ApiProblem> providerFailed(ModelOperationException error) {
        return (switch (error.failure()) {
                    case PROVIDER_TIMEOUT ->
                            ApiProblem.problem(
                                    504,
                                    "model_provider_timeout",
                                    "Model provider timeout",
                                    "The selected model did not reply within 60 seconds.");
                    case PROVIDER_ERROR ->
                            ApiProblem.problem(
                                    502,
                                    "model_provider_error",
                                    "Model provider error",
                                    "The selected model did not return a valid reply.");
                    default -> ApiProblem.INTERNAL_ERROR;
                })
                .toResponse();
    }

    static final class InvalidInput extends RuntimeException {
        private final ApiProblem problem;

        InvalidInput(ApiProblem problem) {
            this.problem = problem;
        }
    }
}
