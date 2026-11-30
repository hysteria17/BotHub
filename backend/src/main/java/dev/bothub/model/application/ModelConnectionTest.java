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

    public void test(Connection connection) {
        provider.complete(
                connection,
                List.of(new ModelProvider.Message("user", "Reply with a short greeting.")));
    }
}
