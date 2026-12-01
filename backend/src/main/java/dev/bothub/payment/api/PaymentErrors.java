package dev.bothub.payment.api;

import dev.bothub.auth.api.ApiProblem;
import dev.bothub.payment.application.PaymentFailure;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@Order(0)
@RestControllerAdvice(assignableTypes = PaymentController.class)
class PaymentErrors {
    static final ApiProblem INVALID_QUERY =
            ApiProblem.problem(
                    400,
                    "invalid_query_parameter",
                    "Invalid query parameter",
                    "Use supported query parameters and values.");
    static final ApiProblem INVALID_CARD_ID =
            ApiProblem.problem(
                    400,
                    "invalid_payment_card_id",
                    "Invalid payment card ID",
                    "Use a positive decimal payment card ID.");

    @ExceptionHandler(InvalidInput.class)
    ResponseEntity<ApiProblem> invalidInput(InvalidInput error) {
        return error.problem.toResponse();
    }

    @ExceptionHandler(PaymentFailure.class)
    ResponseEntity<ApiProblem> operationFailed(PaymentFailure error) {
        return (switch (error.reason()) {
                    case CARD_NOT_FOUND ->
                            ApiProblem.problem(
                                    404,
                                    "payment_card_not_found",
                                    "Payment card not found",
                                    "The selected payment card is unavailable.");
                    case BALANCE_OVERFLOW ->
                            ApiProblem.problem(
                                    409,
                                    "botties_balance_overflow",
                                    "Bottie balance overflow",
                                    "There is not enough room in the balance for this purchase.");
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
