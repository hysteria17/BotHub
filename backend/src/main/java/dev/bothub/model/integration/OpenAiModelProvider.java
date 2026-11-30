package dev.bothub.model.integration;

import dev.bothub.model.application.ModelOperationException;
import dev.bothub.model.application.ModelOperationException.Failure;
import dev.bothub.model.application.ModelProvider;
import dev.bothub.model.domain.ModelSettings.Connection;
import dev.bothub.text.MessageText;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.LongSupplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Component
class OpenAiModelProvider implements ModelProvider {
    private final ObjectMapper mapper;
    private final HttpClient client;
    private final Duration deadline;
    private final LongSupplier nanoTime;

    @Autowired
    OpenAiModelProvider(ObjectMapper mapper) {
        this(mapper, createClient(), Duration.ofSeconds(60));
    }

    OpenAiModelProvider(ObjectMapper mapper, HttpClient client, Duration deadline) {
        this(mapper, client, deadline, System::nanoTime);
    }

    OpenAiModelProvider(
            ObjectMapper mapper, HttpClient client, Duration deadline, LongSupplier nanoTime) {
        this.mapper = mapper;
        this.client = client;
        this.deadline = deadline;
        this.nanoTime = nanoTime;
    }

    private static HttpClient createClient() {
        // The JDK reads this property when it initializes its HTTP exchange implementation.
        System.setProperty("jdk.httpclient.redirects.retrylimit", "1");
        return HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .version(HttpClient.Version.HTTP_1_1)
                .build();
    }

    @Override
    public String complete(Connection connection, List<Message> messages) {
        String base = connection.apiBaseUrl().toString();
        URI endpoint = URI.create(base.replaceFirst("/+$", "") + "/chat/completions");
        var request =
                HttpRequest.newBuilder(endpoint)
                        .timeout(deadline)
                        .header("Content-Type", "application/json")
                        .POST(
                                HttpRequest.BodyPublishers.ofString(
                                        mapper.writeValueAsString(
                                                new CompletionRequest(
                                                        connection.name(), messages, false))));
        if (!connection.apiToken().isEmpty()) {
            request.header("Authorization", "Bearer " + connection.apiToken());
        }
        var outgoing = request.build();
        long started = nanoTime.getAsLong();
        var exchange = client.sendAsync(outgoing, HttpResponse.BodyHandlers.ofByteArray());
        HttpResponse<byte[]> response;
        try {
            response =
                    exchange.get(
                            deadline.toNanos() - (nanoTime.getAsLong() - started),
                            TimeUnit.NANOSECONDS);
            if (nanoTime.getAsLong() - started >= deadline.toNanos()) {
                throw new TimeoutException();
            }
        } catch (TimeoutException error) {
            exchange.cancel(true);
            throw new ModelOperationException(Failure.PROVIDER_TIMEOUT);
        } catch (InterruptedException error) {
            exchange.cancel(true);
            Thread.currentThread().interrupt();
            throw new ModelOperationException(Failure.PROVIDER_ERROR);
        } catch (ExecutionException error) {
            throw new ModelOperationException(
                    error.getCause() instanceof HttpTimeoutException
                            ? Failure.PROVIDER_TIMEOUT
                            : Failure.PROVIDER_ERROR);
        }

        String reply = validatedReply(response);
        if (nanoTime.getAsLong() - started >= deadline.toNanos()) {
            throw new ModelOperationException(Failure.PROVIDER_TIMEOUT);
        }
        if (reply == null) {
            throw new ModelOperationException(Failure.PROVIDER_ERROR);
        }
        return reply;
    }

    private String validatedReply(HttpResponse<byte[]> response) {
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            return null;
        }
        try {
            var choices = mapper.readTree(response.body()).path("choices");
            var message = choices.path(0).path("message");
            var content = message.path("content");
            if (choices.isArray()
                    && "assistant".equals(message.path("role").asString(null))
                    && content.isString()) {
                String reply = content.asString();
                if (MessageText.isValidUnicode(reply) && !MessageText.isBlank(reply)) {
                    return reply;
                }
            }
        } catch (JacksonException error) {
            // The provider response cannot be used as a reply.
        }
        return null;
    }

    private record CompletionRequest(String model, List<Message> messages, boolean stream) {}
}
