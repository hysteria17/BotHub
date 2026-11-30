package dev.bothub.model.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.bothub.model.application.ModelOperationException;
import dev.bothub.model.application.ModelOperationException.Failure;
import dev.bothub.model.application.ModelProvider.Message;
import dev.bothub.model.domain.ModelSettings.Connection;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.ObjectMapper;

class OpenAiModelProviderTest {
    private static final URI BASE = URI.create("http://127.0.0.1:11434/custom/%76%31///");
    private static final String VALID_REPLY =
            """
            {"choices":[{"message":{"role":"assistant","content":"Hello"}}]}
            """;
    private final HttpClient transport = mock(HttpClient.class);
    private final ObjectMapper mapper = new ObjectMapper();

    @ParameterizedTest
    @ValueSource(strings = {"", "synthetic-bearer"})
    void preservesBasePathIdentifierMessagesAndExplicitCredential(String token) throws Exception {
        respond(201, VALID_REPLY);
        var provider = new OpenAiModelProvider(mapper, transport, Duration.ofSeconds(60));
        var messages = List.of(new Message("system", "System"), new Message("user", "A message"));
        assertThat(provider.complete(new Connection(BASE, token, " Model/Tag "), messages))
                .isEqualTo("Hello");

        var captured = ArgumentCaptor.forClass(HttpRequest.class);
        verify(transport).sendAsync(captured.capture(), any());
        var request = captured.getValue();
        assertThat(request.uri().toString())
                .isEqualTo("http://127.0.0.1:11434/custom/%76%31/chat/completions");
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.timeout()).contains(Duration.ofSeconds(60));
        assertThat(request.headers().firstValue("Content-Type")).contains("application/json");
        assertThat(request.headers().allValues("Authorization"))
                .containsExactlyElementsOf(
                        token.isEmpty() ? List.of() : List.of("Bearer " + token));

        var body = mapper.readTree(requestBody(request));
        assertThat(body.get("model").asString()).isEqualTo(" Model/Tag ");
        assertThat(body.get("stream").asBoolean()).isFalse();
        assertThat(body.get("messages")).isEqualTo(mapper.valueToTree(messages));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "not JSON",
                "null",
                "{}",
                "{\"choices\":[]}",
                "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"  \"}}]}",
                "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":2}}]}",
                "{\"choices\":[{\"message\":{\"role\":\"user\",\"content\":\"Hello\"}}]}",
                "{\"choices\":[{}, {\"message\":{\"role\":\"assistant\",\"content\":\"Hello\"}}]}"
            })
    void rejectsInvalidReplies(String body) {
        respond(200, body);
        assertFailure(Failure.PROVIDER_ERROR, Duration.ofSeconds(60));
    }

    @ParameterizedTest
    @ValueSource(ints = {302, 401, 500})
    void rejectsNonSuccessResponsesEvenWithValidReply(int status) {
        respond(status, VALID_REPLY);
        assertFailure(Failure.PROVIDER_ERROR, Duration.ofSeconds(60));
        verify(transport).sendAsync(any(), any());
    }

    @Test
    void sanitizesTransportFailuresAndClassifiesTransportTimeout() {
        when(transport.<byte[]>sendAsync(any(), any()))
                .thenReturn(
                        CompletableFuture.failedFuture(new IOException("synthetic provider error")))
                .thenReturn(
                        CompletableFuture.failedFuture(
                                new HttpTimeoutException("synthetic timeout")));
        assertFailure(Failure.PROVIDER_ERROR, Duration.ofSeconds(60));
        assertFailure(Failure.PROVIDER_TIMEOUT, Duration.ofSeconds(60));
    }

    @Test
    void cancelsAnExchangeThatHasNotReceivedTheCompleteBodyBeforeTheDeadline() {
        var incomplete = new CompletableFuture<HttpResponse<byte[]>>();
        when(transport.<byte[]>sendAsync(any(), any())).thenReturn(incomplete);
        assertFailure(Failure.PROVIDER_TIMEOUT, Duration.ofMillis(5));
        assertThat(incomplete.isCancelled()).isTrue();
    }

    @Test
    void countsReplyValidationAgainstTheProviderDeadline() {
        respond(200, VALID_REPLY);
        var now = new AtomicLong();
        var validatingMapper = mock(ObjectMapper.class);
        when(validatingMapper.writeValueAsString(any())).thenReturn("{}");
        when(validatingMapper.readTree(any(byte[].class)))
                .thenAnswer(
                        invocation -> {
                            now.set(Duration.ofSeconds(60).toNanos());
                            return mapper.readTree(invocation.<byte[]>getArgument(0));
                        });
        var provider =
                new OpenAiModelProvider(
                        validatingMapper, transport, Duration.ofSeconds(60), now::get);
        assertThatThrownBy(() -> provider.complete(new Connection(BASE, "", "model"), List.of()))
                .isInstanceOfSatisfying(
                        ModelOperationException.class,
                        error -> assertThat(error.failure()).isEqualTo(Failure.PROVIDER_TIMEOUT));
    }

    private void assertFailure(Failure failure, Duration deadline) {
        var provider = new OpenAiModelProvider(mapper, transport, deadline);
        assertThatThrownBy(
                        () ->
                                provider.complete(
                                        new Connection(BASE, "", "model"),
                                        List.of(new Message("user", "Hello"))))
                .isInstanceOfSatisfying(
                        ModelOperationException.class,
                        error -> {
                            assertThat(error.failure()).isEqualTo(failure);
                            assertThat(error.getCause()).isNull();
                        });
    }

    private void respond(int status, String body) {
        @SuppressWarnings("unchecked")
        HttpResponse<byte[]> reply = mock(HttpResponse.class);
        when(reply.statusCode()).thenReturn(status);
        when(reply.body()).thenReturn(body.getBytes(StandardCharsets.UTF_8));
        when(transport.<byte[]>sendAsync(any(), any()))
                .thenReturn(CompletableFuture.completedFuture(reply));
    }

    private static String requestBody(HttpRequest request) {
        var body = new CompletableFuture<String>();
        var collected = new StringBuilder();
        request.bodyPublisher()
                .orElseThrow()
                .subscribe(
                        new Flow.Subscriber<ByteBuffer>() {
                            @Override
                            public void onSubscribe(Flow.Subscription subscription) {
                                subscription.request(Long.MAX_VALUE);
                            }

                            @Override
                            public void onNext(ByteBuffer bytes) {
                                collected.append(StandardCharsets.UTF_8.decode(bytes));
                            }

                            @Override
                            public void onError(Throwable error) {
                                body.completeExceptionally(error);
                            }

                            @Override
                            public void onComplete() {
                                body.complete(collected.toString());
                            }
                        });
        return body.join();
    }
}
