package dev.bothub.model.application;

import dev.bothub.model.domain.ModelSettings.Connection;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
public class ModelConnectionTest {
    private final ModelProvider provider;

    ModelConnectionTest(ModelProvider provider) {
        this.provider = provider;
    }

    public void test(long accountId, Connection connection) {
        try {
            provider.complete(
                    connection,
                    List.of(new ModelProvider.Message("user", "Reply with a short greeting.")));
        } catch (ModelOperationException error) {
            ModelEvents.failure(
                    "model_connection_test_failed", accountId, null, error.failure().code());
            throw error;
        }
        ModelEvents.success("model_connection_test_succeeded", accountId, null);
    }
}
