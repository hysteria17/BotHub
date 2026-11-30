package dev.bothub.model.api;

import dev.bothub.model.application.ModelConnectionTest;
import dev.bothub.model.application.ModelManagement;
import dev.bothub.model.domain.ModelDetails;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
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

    @GetMapping(ModelRequest.COLLECTION)
    ModelManagement.Page list(HttpServletRequest request) {
        return models.list(ModelQuery.parse(request.getParameterMap()));
    }

    @GetMapping(ModelRequest.DETAIL)
    ModelDetails view(@PathVariable String modelId, HttpServletRequest request) {
        return models.view(ModelQuery.id(modelId), ModelRequest.from(request)::identify);
    }

    @PostMapping(path = ModelRequest.COLLECTION, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ModelDetails> create(@RequestBody JsonNode body, HttpServletRequest request) {
        var model =
                models.create(
                        ModelRequest.from(request).accountId(), ModelInput.settings(body, null));
        return ResponseEntity.created(URI.create(ModelRequest.COLLECTION + "/" + model.id()))
                .body(model);
    }

    @PatchMapping(path = ModelRequest.DETAIL, consumes = "application/merge-patch+json")
    ModelDetails update(
            @PathVariable String modelId, @RequestBody JsonNode body, HttpServletRequest request) {
        var modelRequest = ModelRequest.from(request);
        return models.update(
                modelRequest.accountId(),
                ModelQuery.id(modelId),
                modelRequest::identify,
                current -> ModelInput.settings(body, current));
    }

    @DeleteMapping(ModelRequest.DETAIL)
    ResponseEntity<Void> delete(@PathVariable String modelId, HttpServletRequest request) {
        var modelRequest = ModelRequest.from(request);
        models.delete(modelRequest.accountId(), ModelQuery.id(modelId), modelRequest::identify);
        return ResponseEntity.noContent().build();
    }

    @PostMapping(path = ModelRequest.TEST, consumes = MediaType.APPLICATION_JSON_VALUE)
    Map<String, Boolean> testConnection(@RequestBody JsonNode body) {
        connectionTest.test(ModelInput.connection(body));
        return Map.of("connected", true);
    }
}
