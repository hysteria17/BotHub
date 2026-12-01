package dev.bothub.chat.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import dev.bothub.auth.application.Account;
import dev.bothub.auth.application.AccountAuthentication;
import dev.bothub.auth.persistence.UserRepository;
import dev.bothub.bot.persistence.BotRepository;
import dev.bothub.chat.application.ChatFailure;
import dev.bothub.chat.application.ChatSender;
import dev.bothub.chat.application.ChatTransactions;
import dev.bothub.chat.domain.ChatView;
import dev.bothub.model.application.ModelOperationException;
import dev.bothub.model.application.ModelOperationException.Failure;
import dev.bothub.model.persistence.ModelRepository;
import dev.bothub.observability.ApiRequestLoggingFilter;
import dev.bothub.payment.persistence.PaymentCardRepository;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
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
@MockitoBean(
        types = {
            UserRepository.class,
            BotRepository.class,
            ModelRepository.class,
            PaymentCardRepository.class
        })
class ChatHttpTest {
    private static final String MODELS = "/api/v1/chat-models";
    private static final String CURRENT = "/api/v1/bots/42/conversations/current";
    private static final String SEND = CURRENT + "/messages";
    private static final String JSON = "application/json";

    @Autowired private WebApplicationContext context;
    @Autowired private FilterChainProxy securityFilters;
    @Autowired private ApiRequestLoggingFilter logging;
    @Autowired private ObjectMapper mapper;
    @MockitoBean private AccountAuthentication accounts;
    @MockitoBean private ChatTransactions chats;
    @MockitoBean private ChatSender sender;
    private MockMvc http;
    private MockHttpSession owner;
    private String csrf;

    @BeforeEach
    void fixtures() throws Exception {
        http =
                MockMvcBuilders.webAppContextSetup(context)
                        .addFilters(logging, securityFilters)
                        .build();
        when(accounts.currentAccount(1L)).thenReturn(new Account(1L, "Owner", false, 150));
        when(accounts.currentAccount(2L)).thenReturn(new Account(2L, "Other", false, 150));
        when(accounts.currentAccount(3L)).thenReturn(new Account(3L, "Admin", true, 150));
        when(accounts.currentAccount(4L)).thenThrow(new AccessDeniedException("blocked"));
        owner = session(1);
        csrf =
                json(http.perform(get("/api/v1/auth/csrf-token").session(owner)).andReturn())
                        .get("token")
                        .asString();
    }

    @Test
    void checksCsrfAndActiveAccountAndLogsTemplatedPaths(CapturedOutput logs) throws Exception {
        for (var request : List.of(get(MODELS), get(CURRENT))) {
            var response = http.perform(request).andReturn();
            problem(response, 401, "authentication_required");
            assertThat(response.getResponse().getHeader("WWW-Authenticate"))
                    .isEqualTo("Session realm=\"BotHub\"");
            problem(http.perform(request.session(session(4))).andReturn(), 403, "access_denied");
        }
        problem(http.perform(post(SEND).session(owner)).andReturn(), 403, "csrf_failed");
        problem(http.perform(post(SEND)).andReturn(), 403, "csrf_failed");
        assertThat(logs.getAll().lines())
                .anySatisfy(
                        line ->
                                assertThat(line)
                                        .contains(
                                                "http_request",
                                                "path=\"[unmatched]\"",
                                                "403",
                                                "problem=\"csrf_failed\"")
                                        .doesNotContain("/42/"));
        verifyNoInteractions(chats, sender);
    }

    @Test
    void readsUseEachCallersAccountAndValidatePagingAndPath() throws Exception {
        when(chats.models(any()))
                .thenReturn(
                        new ChatView.Page<>(
                                List.of(
                                        new ChatView.ModelOption(
                                                "9007199254740993", "local:model", 5)),
                                0,
                                25,
                                false));
        var model = json(http.perform(get(MODELS).session(owner)).andReturn()).get("items").get(0);
        assertThat(model.propertyNames())
                .containsExactlyInAnyOrder("id", "name", "requestCostBotties");
        assertThat(model.get("requestCostBotties").asInt()).isEqualTo(5);

        when(chats.history(anyLong(), eq(42L), any()))
                .thenAnswer(
                        invocation -> {
                            var query =
                                    invocation.<dev.bothub.http.CollectionQuery<?>>getArgument(2);
                            assertThat(query.offset()).isEqualTo(214748364700L);
                            return new ChatView.History(
                                    null,
                                    new ChatView.Page<>(
                                            List.of(), query.page(), query.pageSize(), false));
                        });
        for (long id : List.of(1L, 2L, 3L)) {
            var read =
                    http.perform(
                                    get(CURRENT)
                                            .session(session(id))
                                            .param("page", "2147483647")
                                            .param("pageSize", "100"))
                            .andReturn();
            assertThat(read.getResponse().getStatus()).isEqualTo(200);
            assertThat(read.getResponse().getHeader("Cache-Control")).isEqualTo("no-store");
            assertThat(json(read).get("conversation").isNull()).isTrue();
            verify(chats).history(eq(id), eq(42L), any());
        }
        for (var invalid :
                List.of(
                        get(MODELS).param("sort", "id"),
                        get(CURRENT).param("page", "0", "1"),
                        get(CURRENT).param("pageSize", "101"),
                        get(MODELS).param("page", "2147483648"),
                        get(CURRENT).param("userId", "2"))) {
            problem(
                    http.perform(invalid.session(owner)).andReturn(),
                    400,
                    "invalid_query_parameter");
        }
        problem(
                http.perform(get(CURRENT.replace("/42/", "/9223372036854775808/")).session(owner))
                        .andReturn(),
                400,
                "invalid_bot_id");
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "{}|/content|required",
                "[]|''|invalid_type",
                "null|''|invalid_type",
                "{\"content\":null}|/content|required",
                "{\"content\":false}|/content|invalid_type",
                "{\"content\":\"  \"}|/content|blank",
                "{\"content\":\"\\u0000\"}|/content|invalid_value",
                "{\"content\":\"\\uD800\"}|/content|invalid_value",
                "{\"content\":\"hi\",\"modelId\":null}|/modelId|required",
                "{\"content\":\"hi\",\"modelId\":7}|/modelId|invalid_type",
                "{\"content\":\"hi\",\"modelId\":\"07\"}|/modelId|invalid_value",
                "{\"content\":\"hi\",\"modelId\":\"9223372036854775808\"}|/modelId|invalid_value",
                "{\"content\":\"hi\",\"a~/b\":\"private\"}|/a~0~1b|unknown_field"
            })
    void returnsFieldPointersForInvalidJsonValues(String body, String pointer, String code)
            throws Exception {
        var response = send(post(SEND).contentType(JSON).content(body));
        problem(response, 422, "validation_failed");
        var issue = json(response).get("errors").get(0);
        assertThat(issue.get("pointer").asString()).isEqualTo(pointer);
        assertThat(issue.get("code").asString()).isEqualTo(code);
        assertThat(issue.get("location").asString()).isEqualTo("body");
        assertThat(response.getResponse().getContentAsString()).doesNotContain("private");
        verifyNoInteractions(sender);
    }

    @Test
    void rejectsMalformedRequestsWithoutCallingTheSender() throws Exception {
        for (String body : List.of("", "{", "{} {}")) {
            problem(send(post(SEND).contentType(JSON).content(body)), 400, "invalid_request_body");
        }
        problem(
                send(post(SEND).contentType("text/plain").content("private")),
                415,
                "unsupported_media_type");
        problem(
                send(post(SEND).param("page", "0").contentType(JSON).content("{}")),
                400,
                "invalid_query_parameter");
        verifyNoInteractions(sender);
    }

    @Test
    void sendsTheExactUserTextAndReturnsSanitizedProviderFailures() throws Exception {
        when(sender.send(eq(1L), eq(42L), isNull(), eq("  test 😀\n ")))
                .thenThrow(new ModelOperationException(Failure.PROVIDER_ERROR))
                .thenThrow(new ModelOperationException(Failure.PROVIDER_TIMEOUT));
        String body = mapper.createObjectNode().put("content", "  test 😀\n ").toString();
        for (int status : List.of(502, 504)) {
            var response = send(post(SEND).contentType(JSON).content(body));
            problem(
                    response,
                    status,
                    status == 502 ? "model_provider_error" : "model_provider_timeout");
            assertThat(response.getResponse().getContentAsString()).doesNotContain("test");
        }
    }

    @Test
    void returnsTheChargeAndBalanceOrAnInsufficientFundsConflict() throws Exception {
        var insufficient = org.mockito.Mockito.mock(ChatFailure.class);
        when(insufficient.reason()).thenReturn(ChatFailure.Reason.INSUFFICIENT_BOTTIES);
        var conversation = new ChatView.Conversation("21", "42", "7");
        var now = java.time.Instant.parse("2026-01-01T12:00:00Z");
        var user = new ChatView.Message("1", "user", "Question", null, null, now);
        var assistant = new ChatView.Message("2", "assistant", "Reply", "7", "local:model", now);
        when(sender.send(1L, 42L, 7L, "Question"))
                .thenReturn(new ChatView.SendResult(conversation, user, assistant, 5, 145))
                .thenThrow(insufficient);
        String body =
                """
                {"content":"Question","modelId":"7"}
                """;
        var sent = send(post(SEND).contentType(JSON).content(body));
        assertThat(sent.getResponse().getStatus()).isEqualTo(200);
        assertThat(json(sent).get("chargedBotties").asInt()).isEqualTo(5);
        assertThat(json(sent).get("bottiesBalance").asInt()).isEqualTo(145);
        var denied = send(post(SEND).contentType(JSON).content(body));
        problem(denied, 409, "insufficient_botties");
        assertThat(json(denied).get("type").asString()).isEqualTo("/problems/insufficient-botties");
    }

    private MvcResult send(MockHttpServletRequestBuilder request) throws Exception {
        return http.perform(request.session(owner).header("X-CSRF-TOKEN", csrf)).andReturn();
    }

    private void problem(MvcResult result, int status, String code) throws Exception {
        var response = result.getResponse();
        assertThat(response.getStatus())
                .withFailMessage(response.getContentAsString())
                .isEqualTo(status);
        assertThat(response.getContentType()).startsWith("application/problem+json");
        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(response.getHeader("X-Request-ID")).isNotBlank();
        assertThat(json(result).get("code").asString()).isEqualTo(code);
    }

    private JsonNode json(MvcResult response) throws Exception {
        return mapper.readTree(response.getResponse().getContentAsByteArray());
    }

    private static MockHttpSession session(long accountId) {
        var session = new MockHttpSession();
        session.setAttribute(
                HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
                new SecurityContextImpl(
                        UsernamePasswordAuthenticationToken.authenticated(
                                accountId, null, List.of())));
        return session;
    }
}
