package dev.bothub.model.api;

import dev.bothub.auth.application.Account;
import dev.bothub.model.application.ModelConnectionTest;
import dev.bothub.model.application.ModelEvents;
import dev.bothub.model.application.ModelManagement;
import dev.bothub.model.domain.ModelDetails;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
class ModelController {
    private final ModelManagement models;
    private final ModelConnectionTest connectionTest;

    ModelController(ModelManagement models, ModelConnectionTest connectionTest) {
        this.models = models;
        this.connectionTest = connectionTest;
    }

    @GetMapping(ModelRoutes.COLLECTION)
    ModelManagement.Page list(
            @AuthenticationPrincipal Account account, HttpServletRequest request) {
        var page = models.list(ModelQuery.parse(request.getParameterMap()));
        ModelEvents.success("model_listed", account.id(), null);
        return page;
    }

    @GetMapping(ModelRoutes.DETAIL)
    ModelDetails view(@PathVariable String modelId, @AuthenticationPrincipal Account account) {
        long id = ModelQuery.id(modelId);
        var model = models.view(id);
        ModelEvents.success("model_viewed", account.id(), id);
        return model;
    }

    @PostMapping(path = ModelRoutes.COLLECTION, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ModelDetails> create(
            @RequestBody JsonNode body, @AuthenticationPrincipal Account account) {
        var model = models.create(account.id(), ModelInput.settings(body, null));
        return ResponseEntity.created(URI.create(ModelRoutes.COLLECTION + "/" + model.id()))
                .body(model);
    }

    @PatchMapping(path = ModelRoutes.DETAIL, consumes = "application/merge-patch+json")
    ModelDetails update(
            @PathVariable String modelId,
            @RequestBody JsonNode body,
            @AuthenticationPrincipal Account account) {
        return models.update(
                account.id(),
                ModelQuery.id(modelId),
                current -> ModelInput.settings(body, current));
    }

    @DeleteMapping(ModelRoutes.DETAIL)
    ResponseEntity<Void> delete(
            @PathVariable String modelId, @AuthenticationPrincipal Account account) {
        models.delete(account.id(), ModelQuery.id(modelId));
        return ResponseEntity.noContent().build();
    }

    @PostMapping(path = ModelRoutes.TEST, consumes = MediaType.APPLICATION_JSON_VALUE)
    Map<String, Boolean> testConnection(
            @RequestBody JsonNode body, @AuthenticationPrincipal Account account) {
        connectionTest.test(account.id(), ModelInput.connection(body));
        return Map.of("connected", true);
    }
}
