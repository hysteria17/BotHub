package dev.bothub.model.application;

import dev.bothub.model.domain.ModelSettings.Connection;
import java.util.List;

public interface ModelProvider {
    String complete(Connection connection, List<Message> messages);

    record Message(String role, String content) {}
}
