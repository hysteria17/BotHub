package dev.bothub.model.api;

import dev.bothub.auth.api.ApiProblem;
import dev.bothub.model.application.ModelOperationException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@Order(0)
@RestControllerAdvice(assignableTypes = ModelController.class)
class ModelErrors {
    @ExceptionHandler(ModelApiException.class)
    ResponseEntity<ApiProblem> invalidInput(ModelApiException error, HttpServletRequest request) {
        return ModelRequest.recordProblem(request, error.problem()).toResponse();
    }

    @ExceptionHandler(ModelOperationException.class)
    ResponseEntity<ApiProblem> failedOperation(
            ModelOperationException error, HttpServletRequest request) {
        ApiProblem problem =
                switch (error.failure()) {
                    case NOT_FOUND ->
                            ApiProblem.problem(
                                    404,
                                    "model_not_found",
                                    "Model not found",
                                    "The requested model is unavailable.");
                    case NAME_CONFLICT ->
                            ApiProblem.problem(
                                    409,
                                    "model_name_already_exists",
                                    "Model identifier already exists",
                                    "A model with this identifier already exists.");
                    case PROVIDER_ERROR ->
                            ApiProblem.problem(
                                    502,
                                    "model_provider_error",
                                    "Model provider error",
                                    "The model provider did not return a valid reply. Check the connection settings and try again.");
                    case PROVIDER_TIMEOUT ->
                            ApiProblem.problem(
                                    504,
                                    "model_provider_timeout",
                                    "Model provider timeout",
                                    "The model provider did not reply within 60 seconds.");
                };
        return ModelRequest.recordProblem(request, problem).toResponse();
    }
}
