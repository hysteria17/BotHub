package dev.bothub.model.api;

import dev.bothub.auth.api.ApiProblem;
import dev.bothub.model.application.ModelOperationException;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@Order(0)
@RestControllerAdvice(assignableTypes = ModelController.class)
class ModelErrors {
    @ExceptionHandler(ModelApiException.class)
    ResponseEntity<ApiProblem> invalidInput(ModelApiException error) {
        return error.problem().toResponse();
    }

    @ExceptionHandler(ModelOperationException.class)
    ResponseEntity<ApiProblem> failedOperation(ModelOperationException error) {
        ApiProblem problem =
                switch (error.failure()) {
                    case NOT_FOUND ->
                            ApiProblem.problem(
                                    404,
                                    error.failure().code(),
                                    "Model not found",
                                    "The requested model is unavailable.");
                    case NAME_CONFLICT ->
                            ApiProblem.problem(
                                    409,
                                    error.failure().code(),
                                    "Model identifier already exists",
                                    "A model with this identifier already exists.");
                    case PROVIDER_ERROR ->
                            ApiProblem.problem(
                                    502,
                                    error.failure().code(),
                                    "Model provider error",
                                    "The model provider did not return a valid reply. Check the connection settings and try again.");
                    case PROVIDER_TIMEOUT ->
                            ApiProblem.problem(
                                    504,
                                    error.failure().code(),
                                    "Model provider timeout",
                                    "The model provider did not reply within 60 seconds.");
                };
        return problem.toResponse();
    }
}
