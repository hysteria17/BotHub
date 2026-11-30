package dev.bothub.model.api;

import dev.bothub.auth.api.ApiProblem;
import dev.bothub.model.application.ModelEvents;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.server.PathContainer;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

public final class ModelRequest {
    public static final String COLLECTION = "/api/v1/models";
    public static final String TEST = COLLECTION + "/test-connection";
    public static final String DETAIL = COLLECTION + "/{modelId}";
    private static final PathPatternParser PATHS = PathPatternParser.defaultInstance;
    private static final PathPattern COLLECTION_PATTERN = PATHS.parse(COLLECTION);
    private static final PathPattern TEST_PATTERN = PATHS.parse(TEST);
    private static final PathPattern DETAIL_PATTERN = PATHS.parse(DETAIL);
    private static final String ATTRIBUTE = ModelRequest.class.getName();

    private final Operation operation;
    private Long accountId;
    private Long modelId;
    private ApiProblem problem;

    private ModelRequest(Operation operation) {
        this.operation = operation;
    }

    public static ModelRequest start(HttpServletRequest request) {
        String route = route(request);
        if (route == null) {
            return null;
        }
        Operation operation =
                switch (route) {
                    case COLLECTION ->
                            switch (request.getMethod()) {
                                case "GET", "HEAD" -> Operation.LIST;
                                case "POST" -> Operation.CREATE;
                                default -> null;
                            };
                    case TEST, DETAIL ->
                            switch (request.getMethod()) {
                                case "POST" -> TEST.equals(route) ? Operation.TEST : null;
                                case "GET", "HEAD" -> Operation.VIEW;
                                case "PATCH" -> Operation.UPDATE;
                                case "DELETE" -> Operation.DELETE;
                                default -> null;
                            };
                    default -> null;
                };
        if (operation == null) {
            return null;
        }
        var modelRequest = new ModelRequest(operation);
        request.setAttribute(ATTRIBUTE, modelRequest);
        return modelRequest;
    }

    public static String route(HttpServletRequest request) {
        try {
            var path =
                    PathContainer.parsePath(
                            request.getRequestURI().substring(request.getContextPath().length()));
            if (COLLECTION_PATTERN.matches(path)) {
                return COLLECTION;
            }
            if (TEST_PATTERN.matches(path)) {
                return TEST;
            }
            return DETAIL_PATTERN.matches(path) ? DETAIL : null;
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    public static ModelRequest from(HttpServletRequest request) {
        return (ModelRequest) request.getAttribute(ATTRIBUTE);
    }

    public static ApiProblem recordProblem(HttpServletRequest request, ApiProblem problem) {
        var modelRequest = from(request);
        if (modelRequest != null) {
            modelRequest.problem = problem;
        }
        return problem;
    }

    public static void accountResolved(HttpServletRequest request, long accountId) {
        var modelRequest = from(request);
        if (modelRequest != null) {
            modelRequest.accountId = accountId;
        }
    }

    long accountId() {
        return accountId;
    }

    void identify(long modelId) {
        this.modelId = modelId;
    }

    public void finish(int status) {
        if (status < 400) {
            if (operation.success != null) {
                ModelEvents.success(operation.success, accountId, modelId);
            }
            return;
        }
        String reason = problem == null ? "internal_error" : problem.code();
        String event =
                switch (reason) {
                    case "authentication_required",
                            "access_denied",
                            "csrf_failed",
                            "invalid_request_body",
                            "invalid_query_parameter",
                            "invalid_model_id",
                            "unsupported_media_type",
                            "validation_failed" ->
                            "model_request_rejected";
                    default -> operation.failure;
                };
        ModelEvents.failure(event, accountId, modelId, reason);
    }

    private enum Operation {
        LIST("model_listed", "model_list_failed"),
        VIEW("model_viewed", "model_view_failed"),
        CREATE(null, "model_create_failed"),
        UPDATE(null, "model_update_failed"),
        DELETE(null, "model_delete_failed"),
        TEST("model_connection_test_succeeded", "model_connection_test_failed");

        private final String success;
        private final String failure;

        Operation(String success, String failure) {
            this.success = success;
            this.failure = failure;
        }
    }
}
