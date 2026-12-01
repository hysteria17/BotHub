package dev.bothub.model.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import dev.bothub.auth.persistence.User;
import dev.bothub.auth.persistence.UserRepository;
import dev.bothub.bot.persistence.BotRepository;
import dev.bothub.chat.application.ChatTransactions;
import dev.bothub.http.CollectionQuery;
import dev.bothub.model.application.ModelEvents;
import dev.bothub.model.application.ModelOperationException;
import dev.bothub.model.application.ModelOperationException.Failure;
import dev.bothub.model.application.ModelProvider;
import dev.bothub.model.application.ModelProvider.Message;
import dev.bothub.model.domain.ModelSettings.Connection;
import dev.bothub.model.domain.ModelSortField;
import dev.bothub.model.persistence.Model;
import dev.bothub.model.persistence.ModelRepository;
import dev.bothub.observability.ApiRequestLoggingFilter;
import dev.bothub.payment.persistence.PaymentCardRepository;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.logback.StructuredLogEncoder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(
        properties = {
            "spring.autoconfigure.exclude=org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration",
            "spring.flyway.enabled=false",
            "spring.data.redis.password="
        })
class ModelHttpTest {
    private static final String MODELS = "/api/v1/models";
    private static final String DETAIL = MODELS + "/1";
    private static final String TEST = MODELS + "/test-connection";
    private static final String JSON = "application/json";
    private static final String MERGE_PATCH = "application/merge-patch+json";
    private static final String CREATE_BODY =
            """
            {"apiBaseUrl":"http://provider.example.test/synthetic-path/v1/",
             "apiToken":"synthetic-credential","name":" Synthetic/Model ",
             "requestCostBotties":4,"providerName":"Synthetic metadata","description":"Synthetic description"}
            """;

    @Autowired private WebApplicationContext context;
    @Autowired private FilterChainProxy securityFilters;
    @Autowired private ApiRequestLoggingFilter requestLogging;
    @Autowired private ObjectMapper mapper;
    @MockitoBean private BotRepository bots;
    @MockitoBean private UserRepository users;
    @MockitoBean private ModelRepository repository;
    @MockitoBean private PaymentCardRepository paymentCards;
    @MockitoBean private ChatTransactions chats;
    @MockitoBean private ModelProvider provider;
    private final Map<Long, Model> stored = new LinkedHashMap<>();
    private final MockHttpSession session = new MockHttpSession();
    private MockMvc http;
    private User administrator;

    @BeforeEach
    void prepare() {
        http =
                MockMvcBuilders.webAppContextSetup(context)
                        .addFilters(requestLogging, securityFilters)
                        .build();
        var auth = UsernamePasswordAuthenticationToken.authenticated(41L, null, List.of());
        session.setAttribute(
                HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
                new SecurityContextImpl(auth));
        administrator = mock(User.class);
        when(administrator.getId()).thenReturn(41L);
        when(administrator.isAdmin()).thenReturn(true);
        when(administrator.getBottiesBalance()).thenReturn(150);
        when(users.findById(41L)).thenReturn(Optional.of(administrator));
        when(repository.findPage(any()))
                .thenAnswer(
                        invocation -> {
                            CollectionQuery<ModelSortField> query = invocation.getArgument(0);
                            return stored.values().stream()
                                    .skip(query.offset())
                                    .limit(query.pageSize() + 1L)
                                    .toList();
                        });
        when(repository.findById(any()))
                .thenAnswer(
                        invocation ->
                                Optional.ofNullable(stored.get((Long) invocation.getArgument(0))));
        when(repository.lockById(org.mockito.ArgumentMatchers.anyLong()))
                .thenAnswer(
                        invocation ->
                                Optional.ofNullable(stored.get((Long) invocation.getArgument(0))));
        when(repository.saveAndFlush(any()))
                .thenAnswer(
                        invocation -> {
                            Model model = invocation.getArgument(0);
                            if (ReflectionTestUtils.getField(model, "id") == null) {
                                ReflectionTestUtils.setField(model, "id", 1L + stored.size());
                            }
                            stored.put(model.getId(), model);
                            return model;
                        });
        org.mockito.Mockito.doAnswer(
                        invocation -> {
                            Model model = invocation.getArgument(0);
                            stored.remove(model.getId());
                            return null;
                        })
                .when(repository)
                .delete(any());
    }

    @Test
    void checksCsrfBeforeRefreshingAccountAndAuthorizingModels(CapturedOutput output)
            throws Exception {
        assertProblem(http.perform(post(MODELS)).andReturn(), 403, "csrf_failed");
        assertProblem(perform(post(TEST).header("X-CSRF-TOKEN", "invalid")), 403, "csrf_failed");
        var missingCsrf =
                perform(patch(MODELS + "/synthetic-path").contentType(JSON).content("{bad"));
        assertProblem(missingCsrf, 403, "csrf_failed");
        assertThat(perform(get("/api/v1/auth/csrf-token")).getResponse().getStatus())
                .isEqualTo(200);
        verifyNoInteractions(users);

        var missing = http.perform(get(MODELS + "?unknown=synthetic-query")).andReturn();
        assertProblem(missing, 401, "authentication_required");
        assertThat(missing.getResponse().getHeader("WWW-Authenticate"))
                .isEqualTo("Session realm=\"BotHub\"");

        assertThat(perform(get(MODELS)).getResponse().getStatus()).isEqualTo(200);
        when(administrator.isAdmin()).thenReturn(false);
        assertProblem(perform(get(MODELS)), 403, "access_denied");
        for (var request :
                List.of(
                        post(MODELS).contentType(JSON).content("{bad"),
                        post(TEST).contentType(JSON).content("{bad"),
                        patch(MODELS + "/synthetic-path").contentType(JSON).content("{bad"),
                        delete(DETAIL))) {
            assertProblem(write(request), 403, "access_denied");
        }
        when(administrator.isAdmin()).thenReturn(true);
        when(administrator.isBlocked()).thenReturn(true);
        assertProblem(write(delete(DETAIL)), 403, "access_denied");
        when(administrator.isBlocked()).thenReturn(false);
        assertThat(perform(get(MODELS)).getResponse().getStatus()).isEqualTo(200);
        var saved =
                (SecurityContext)
                        session.getAttribute(
                                HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
        assertThat(saved.getAuthentication().getPrincipal()).isEqualTo(41L);
        assertThat(saved.getAuthentication().getAuthorities()).isEmpty();

        assertThat(output.getAll().lines())
                .anySatisfy(
                        line ->
                                assertThat(line)
                                        .contains(
                                                requestId(missingCsrf),
                                                "http_request",
                                                "path=\"[unmatched]\"",
                                                "403",
                                                "problem=\"csrf_failed\"",
                                                "durationMs"));
        assertThat(output.getAll())
                .doesNotContain("synthetic-query", "/synthetic-path", "model_request_rejected");
        verifyNoInteractions(provider);
    }

    @Test
    void handlesAllCrudMethodsAndNeverIncludesStoredCredentials(CapturedOutput output)
            throws Exception {
        var empty = perform(get(MODELS));
        assertThat(json(empty))
                .isEqualTo(
                        mapper.readTree(
                                "{\"items\":[],\"page\":0,\"pageSize\":25,\"hasNext\":false}"));

        var created = write(post(MODELS).contentType(JSON).content(CREATE_BODY));
        assertThat(created.getResponse().getStatus()).isEqualTo(201);
        assertThat(created.getResponse().getHeader("Location")).isEqualTo(DETAIL);
        var details = json(created);
        assertThat(details.get("name").asString()).isEqualTo(" Synthetic/Model ");
        assertThat(details.has("apiToken")).isFalse();
        assertThat(details.get("hasApiToken").asBoolean()).isTrue();
        var viewed = perform(get(created.getResponse().getHeader("Location")));
        assertThat(json(viewed)).isEqualTo(details);
        assertThat(json(perform(get(MODELS))).get("items").get(0)).isEqualTo(details);

        var changed =
                json(
                        write(
                                patch(DETAIL)
                                        .contentType(MERGE_PATCH)
                                        .content(
                                                "{\"requestCostBotties\":0,\"description\":null}")));
        assertThat(changed.get("hasApiToken").asBoolean()).isTrue();
        assertThat(changed.get("description").isNull()).isTrue();
        assertThat(changed.get("providerName")).isEqualTo(details.get("providerName"));
        assertThat(changed.get("requestCostBotties").asInt()).isZero();
        var cleared =
                json(write(patch(DETAIL).contentType(MERGE_PATCH).content("{\"apiToken\":\"\"}")));
        assertThat(cleared.has("apiToken")).isFalse();
        assertThat(cleared.get("hasApiToken").asBoolean()).isFalse();
        var unchanged = write(patch(DETAIL).contentType(MERGE_PATCH).content("{}"));
        assertThat(json(unchanged)).isEqualTo(cleared);

        var deleted = write(delete(DETAIL));
        assertThat(deleted.getResponse().getStatus()).isEqualTo(204);
        assertThat(deleted.getResponse().getContentAsString()).isEmpty();
        assertThat(json(perform(get(MODELS))).get("items").isEmpty()).isTrue();
        var notFound = perform(get(DETAIL));
        assertProblem(notFound, 404, "model_not_found");
        assertProblem(
                write(patch(DETAIL).contentType(MERGE_PATCH).content("{}")),
                404,
                "model_not_found");
        assertProblem(write(delete(DETAIL)), 404, "model_not_found");
        verifyNoInteractions(provider);

        for (var entry :
                Map.of(
                                created,
                                "model_created",
                                unchanged,
                                "model_updated",
                                deleted,
                                "model_deleted",
                                viewed,
                                "model_viewed")
                        .entrySet()) {
            assertThat(
                            output.getAll()
                                    .lines()
                                    .filter(
                                            line ->
                                                    line.contains(requestId(entry.getKey()))
                                                            && line.contains(entry.getValue())))
                    .singleElement()
                    .asString()
                    .contains("success", "accountId=\"41\"", "modelId=\"1\"");
        }
        assertThat(output.getAll().lines().filter(line -> line.contains(requestId(empty))))
                .anySatisfy(line -> assertThat(line).contains("model_listed", "accountId=\"41\""));
        assertThat(output.getAll().lines().filter(line -> line.contains(requestId(notFound))))
                .singleElement()
                .asString()
                .contains("http_request", "problem=\"model_not_found\"");
        assertThat(output.getAll())
                .doesNotContain(
                        "synthetic-credential",
                        "Synthetic/Model",
                        "synthetic-path",
                        "Synthetic metadata",
                        "Synthetic description");
    }

    @Test
    void validatesPathQueryMediaTypeAndJsonFields() throws Exception {
        for (String id : List.of("00", "0", "-1", "9223372036854775808", "abc")) {
            assertProblem(perform(get(MODELS + "/" + id)), 400, "invalid_model_id");
        }
        assertProblem(perform(get(MODELS + "/9223372036854775807")), 404, "model_not_found");
        for (String query :
                List.of(
                        "page=-1",
                        "page=2147483648",
                        "pageSize=101",
                        "pageSize=0",
                        "page=1&page=2",
                        "sort=name,-name",
                        "sort=id,",
                        "sort=description",
                        "extra=1")) {
            assertProblem(perform(get(MODELS + "?" + query)), 400, "invalid_query_parameter");
        }
        var beyond = json(perform(get(MODELS + "?page=2147483647&pageSize=100&sort=-name")));
        assertThat(beyond.get("page").asInt()).isEqualTo(Integer.MAX_VALUE);
        assertThat(beyond.get("items").isEmpty()).isTrue();
        assertThat(beyond.get("hasNext").asBoolean()).isFalse();
        verify(repository)
                .findPage(
                        new CollectionQuery<>(
                                Integer.MAX_VALUE,
                                100,
                                List.of(
                                        new CollectionQuery.Order<>(ModelSortField.NAME, true),
                                        new CollectionQuery.Order<>(ModelSortField.ID, false))));
        assertProblem(
                write(post(MODELS).content("{\"name\":\"sample\"}")),
                415,
                "unsupported_media_type");
        assertProblem(write(post(MODELS).contentType(JSON)), 400, "invalid_request_body");
        assertProblem(
                write(post(MODELS).contentType(JSON).content("{")), 400, "invalid_request_body");
        assertProblem(
                write(post(TEST).contentType(JSON).content("{} {}")), 400, "invalid_request_body");
        assertIssue(write(post(MODELS).contentType(JSON).content("null")), "", "invalid_type");
        assertIssue(write(post(MODELS).contentType(JSON).content("[]")), "", "invalid_type");

        var settings =
                write(
                        post(MODELS)
                                .contentType(JSON)
                                .content(
                                        """
                {"apiBaseUrl":"http://user:pass@example.test?token=secret","apiToken":"not visible",
                 "name":"\u2003","requestCostBotties":1.00000000000000001,"providerName":2,"/~":5}
                """));
        assertIssue(settings, "/apiBaseUrl", "invalid_url");
        assertIssue(settings, "/apiToken", "invalid_token");
        assertIssue(settings, "/name", "blank");
        assertIssue(settings, "/requestCostBotties", "invalid_type");
        assertIssue(settings, "/providerName", "invalid_type");
        assertIssue(settings, "/~1~0", "unknown_field");
        assertIssue(
                write(
                        post(MODELS)
                                .contentType(JSON)
                                .content(
                                        CREATE_BODY.replace(
                                                "\"requestCostBotties\":4",
                                                "\"requestCostBotties\":2147483648"))),
                "/requestCostBotties",
                "out_of_range");

        write(post(MODELS).contentType(JSON).content(CREATE_BODY));
        assertProblem(
                write(patch(DETAIL).contentType(JSON).content("{}")),
                415,
                "unsupported_media_type");
        assertIssue(
                write(patch(DETAIL).contentType(MERGE_PATCH).content("{\"apiToken\":null}")),
                "/apiToken",
                "required");
    }

    @Test
    void checksOnlySuppliedConnectionAndWritesSanitizedCorrelatedJson(CapturedOutput output)
            throws Exception {
        String body =
                """
                {"apiBaseUrl":"http://provider.example.test/synthetic-url/v1",
                 "apiToken":"synthetic-token","name":"synthetic-provider-model"}
                """;
        var connection =
                new Connection(
                        URI.create("http://provider.example.test/synthetic-url/v1"),
                        "synthetic-token",
                        "synthetic-provider-model");
        var messages = List.of(new Message("user", "Reply with a short greeting."));
        when(provider.complete(connection, messages))
                .thenReturn("synthetic reply")
                .thenThrow(new ModelOperationException(Failure.PROVIDER_ERROR))
                .thenThrow(new ModelOperationException(Failure.PROVIDER_TIMEOUT));
        var logger = (Logger) LoggerFactory.getLogger(ModelEvents.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        var httpLogger = (Logger) LoggerFactory.getLogger(ApiRequestLoggingFilter.class);
        var httpAppender = new ListAppender<ILoggingEvent>();
        httpAppender.start();
        httpLogger.addAppender(httpAppender);
        var encoder = new StructuredLogEncoder();
        encoder.setContext(logger.getLoggerContext());
        encoder.setFormat("logstash");
        encoder.start();
        try {
            var success = write(post(TEST).contentType(JSON).content(body));
            assertThat(success.getResponse().getStatus()).isEqualTo(200);
            assertThat(json(success)).isEqualTo(mapper.readTree("{\"connected\":true}"));
            var failure = write(post(TEST).contentType(JSON).content(body));
            assertProblem(failure, 502, "model_provider_error");
            var timeout = write(post(TEST).contentType(JSON).content(body));
            assertProblem(timeout, 504, "model_provider_timeout");
            var rejected = perform(post(TEST).contentType(JSON).content(body));
            assertProblem(rejected, 403, "csrf_failed");

            var entries = new ArrayList<JsonNode>();
            for (var event : appender.list) {
                byte[] bytes = encoder.encode(event);
                assertThat(new String(bytes, java.nio.charset.StandardCharsets.UTF_8))
                        .doesNotContain(
                                "synthetic-token",
                                "synthetic-provider-model",
                                "synthetic-url",
                                "synthetic reply");
                entries.add(mapper.readTree(bytes));
            }
            assertThat(entries).hasSize(3);
            assertLog(entries.get(0), success, "model_connection_test_succeeded", null);
            assertLog(
                    entries.get(1),
                    failure,
                    "model_connection_test_failed",
                    "model_provider_error");
            assertLog(
                    entries.get(2),
                    timeout,
                    "model_connection_test_failed",
                    "model_provider_timeout");
            var requests =
                    httpAppender.list.stream()
                            .map(event -> mapper.readTree(encoder.encode(event)))
                            .toList();
            assertThat(requests)
                    .filteredOn(
                            entry -> entry.get("requestId").asString().equals(requestId(rejected)))
                    .singleElement()
                    .satisfies(
                            entry -> {
                                assertThat(entry.get("event").asString()).isEqualTo("http_request");
                                assertThat(entry.get("problem").asString())
                                        .isEqualTo("csrf_failed");
                                assertThat(entry.get("path").asString()).isEqualTo("[unmatched]");
                            });
            assertThat(requests)
                    .filteredOn(
                            entry -> entry.get("requestId").asString().equals(requestId(success)))
                    .singleElement()
                    .satisfies(entry -> assertThat(entry.has("problem")).isFalse());
            assertThat(output.getAll())
                    .doesNotContain(
                            "synthetic-token",
                            "synthetic-provider-model",
                            "synthetic-url",
                            "synthetic reply");
        } finally {
            logger.detachAppender(appender);
            httpLogger.detachAppender(httpAppender);
            httpAppender.stop();
            encoder.stop();
            appender.stop();
        }
        verifyNoInteractions(repository);
        verify(provider, org.mockito.Mockito.times(3)).complete(connection, messages);
        assertThat(json(perform(get("/api/v1/users/me"))).get("bottiesBalance").asInt())
                .isEqualTo(150);
    }

    private void assertLog(JsonNode event, MvcResult result, String name, String reason) {
        assertThat(event.get("requestId").asString()).isEqualTo(requestId(result));
        assertThat(event.get("accountId").asInt()).isEqualTo(41);
        assertThat(event.get("event").asString()).isEqualTo(name);
        assertThat(event.get("outcome").asString())
                .isEqualTo(reason == null ? "success" : "failure");
        assertThat(event.path("reason").asString(null)).isEqualTo(reason);
    }

    private MvcResult perform(MockHttpServletRequestBuilder request) throws Exception {
        return http.perform(request.session(session)).andReturn();
    }

    private MvcResult write(MockHttpServletRequestBuilder request) throws Exception {
        String csrf = json(perform(get("/api/v1/auth/csrf-token"))).get("token").asString();
        return perform(request.header("X-CSRF-TOKEN", csrf));
    }

    private JsonNode json(MvcResult result) throws Exception {
        return mapper.readTree(result.getResponse().getContentAsByteArray());
    }

    private void assertProblem(MvcResult result, int status, String code) throws Exception {
        var response = result.getResponse();
        assertThat(response.getStatus()).isEqualTo(status);
        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(response.getContentType()).startsWith("application/problem+json");
        assertThat(json(result).get("code").asString()).isEqualTo(code);
    }

    private void assertIssue(MvcResult result, String pointer, String code) throws Exception {
        assertProblem(result, 422, "validation_failed");
        assertThat(json(result).get("errors"))
                .anySatisfy(
                        issue -> {
                            assertThat(issue.get("pointer").asString()).isEqualTo(pointer);
                            assertThat(issue.get("code").asString()).isEqualTo(code);
                        });
    }

    private static String requestId(MvcResult result) {
        return result.getResponse().getHeader("X-Request-ID");
    }

    @TestConfiguration(proxyBeanMethods = false)
    @EnableTransactionManagement
    static class InProcessTransactions {
        @Bean
        PlatformTransactionManager transactionManager() {
            return new AbstractPlatformTransactionManager() {
                @Override
                protected Object doGetTransaction() {
                    return new Object();
                }

                @Override
                protected void doBegin(Object transaction, TransactionDefinition definition) {}

                @Override
                protected void doCommit(DefaultTransactionStatus status) {}

                @Override
                protected void doRollback(DefaultTransactionStatus status) {}
            };
        }
    }
}
