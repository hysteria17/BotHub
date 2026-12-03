package dev.bothub.auth.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.bothub.auth.application.EmailAlreadyRegisteredException;
import dev.bothub.auth.persistence.User;
import dev.bothub.auth.persistence.UserRepository;
import dev.bothub.bot.persistence.BotRepository;
import dev.bothub.chat.application.ChatTransactions;
import dev.bothub.model.persistence.ModelRepository;
import dev.bothub.observability.ApiRequestLoggingFilter;
import dev.bothub.payment.persistence.PaymentCardRepository;
import jakarta.servlet.http.Cookie;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = {
            "spring.autoconfigure.exclude=org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration",
            "spring.flyway.enabled=false",
            "BOTHUB_PASSWORD_RESET_CONSOLE_ENABLED=false",
            "spring.data.redis.password="
        })
class AuthenticationHttpTest {
    private static final String LOGIN = "/auth/login";
    private static final String TOKEN = "/auth/csrf-token";
    private static final String REGISTER = "/auth/register";
    private static final String LOGOUT = "/auth/logout";
    private static final String ACCOUNT = "/users/me";
    private static final String MERGE_PATCH = "application/merge-patch+json";
    private static final String EMAIL = "ADMIN@example.test";
    private static final String PASSWORD = " sample password ";
    private static final String LOGIN_BODY =
            """
            {"email":"ADMIN@example.test","password":" sample password "}
            """;
    private static final String REGISTRATION_BODY =
            """
            {"email":"new@example.test","password":" sample password ","passwordConfirmation":" sample password "}
            """;

    @Autowired private WebApplicationContext context;
    @Autowired private FilterChainProxy securityFilters;
    @Autowired private ApiRequestLoggingFilter requestLogging;
    @Autowired private ObjectMapper mapper;
    @Autowired private PasswordEncoder passwords;
    @MockitoBean private BotRepository bots;
    @MockitoBean private UserRepository users;
    @MockitoBean private ModelRepository models;
    @MockitoBean private PaymentCardRepository paymentCards;
    @MockitoBean private ChatTransactions chats;

    private MockMvc http;
    private User user;

    @BeforeEach
    void accountFixture() {
        http =
                MockMvcBuilders.webAppContextSetup(context)
                        .addFilters(requestLogging, securityFilters)
                        .build();
        user = mock(User.class);
        when(user.getId()).thenReturn(41L);
        when(user.getUsername()).thenReturn("sample-admin");
        when(user.isAdmin()).thenReturn(true);
        when(user.getPasswordHash()).thenReturn(passwords.encode(PASSWORD));
        when(user.getBottiesBalance()).thenReturn(150);
        when(user.getLastDailyRewardAt()).thenReturn(Instant.now());
        when(users.lockByLoginEmail(EMAIL)).thenReturn(Optional.of(user));
        when(users.findById(41L)).thenReturn(Optional.of(user));
        when(users.lockById(41L)).thenReturn(Optional.of(user));
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void acknowledgesResetRequestsWithConsoleDeliveryDisabled(CapturedOutput output)
            throws Exception {
        var provisional = get(TOKEN, null);
        var response =
                post(
                        "/auth/password-reset/request",
                        session(provisional),
                        json(provisional).get("token").asString(),
                        "application/json",
                        "{\"email\":\"active@example.test\"}");
        assertThat(response.getResponse().getStatus()).isEqualTo(202);
        assertThat(json(response).propertyNames()).containsExactly("message");
        verify(users, never()).findActiveByLoginEmail(any());
        assertThat(output.getAll()).doesNotContain("Password reset link:", "active@example.test");
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void correlatesSessionEventsAndApiResponsesWithoutLoggingInput(CapturedOutput output)
            throws Exception {
        MvcResult rejected =
                perform(
                        MockMvcRequestBuilders.post("/api/v1/auth/login?secret=synthetic-query")
                                .header("X-Request-ID", "synthetic-incoming-id")
                                .header("X-CSRF-TOKEN", "synthetic-csrf")
                                .cookie(new Cookie("JSESSIONID", "synthetic-cookie"))
                                .contentType("application/json")
                                .content(LOGIN_BODY),
                        null);
        assertProblem(rejected, 403, "csrf_failed");
        String rejectedId = requestId(rejected);

        MvcResult provisional = get(TOKEN, null);
        MockHttpSession session = session(provisional);
        String csrf = json(provisional).get("token").asString();
        MvcResult failed =
                post(
                        session,
                        csrf,
                        "application/json",
                        LOGIN_BODY.replace(PASSWORD, "wrong-secret"));
        assertProblem(failed, 401, "invalid_credentials");
        MvcResult login = post(session, csrf, "application/json", LOGIN_BODY);
        assertThat(login.getResponse().getStatus()).isEqualTo(200);
        MvcResult logout =
                post(
                        LOGOUT,
                        session,
                        json(get(TOKEN, session)).get("token").asString(),
                        null,
                        null);
        assertThat(logout.getResponse().getStatus()).isEqualTo(204);

        assertThat(output.getAll().lines())
                .anySatisfy(
                        line ->
                                assertThat(line)
                                        .contains(
                                                "http_request",
                                                rejectedId,
                                                "POST",
                                                "path=\"[unmatched]\"",
                                                "403",
                                                "durationMs"));
        assertThat(output.getAll().lines())
                .anySatisfy(
                        line ->
                                assertThat(line)
                                        .contains(
                                                "sign_in_failed",
                                                requestId(failed),
                                                "invalid_credentials")
                                        .doesNotContain("accountId"));
        assertThat(output.getAll().lines())
                .anySatisfy(
                        line ->
                                assertThat(line)
                                        .contains(
                                                "sign_in_succeeded",
                                                requestId(login),
                                                "accountId",
                                                "41"));
        assertThat(output.getAll().lines())
                .anySatisfy(
                        line -> assertThat(line).contains("http_request", requestId(login), "200"));
        assertThat(output.getAll().lines())
                .anySatisfy(
                        line ->
                                assertThat(line)
                                        .contains(
                                                "signed_out",
                                                requestId(logout),
                                                "accountId",
                                                "41"));
        assertThat(output.getAll())
                .doesNotContain(
                        EMAIL,
                        PASSWORD,
                        "wrong-secret",
                        "synthetic-query",
                        "synthetic-incoming-id",
                        "synthetic-csrf",
                        "synthetic-cookie",
                        csrf);
        assertThat(MDC.get("requestId")).isNull();
    }

    private static String requestId(MvcResult result) {
        String id = result.getResponse().getHeader("X-Request-ID");
        assertThat(id).matches("[0-9a-f-]{36}");
        return id;
    }

    @Test
    void signsInAndUsesCurrentDatabaseFlags() throws Exception {
        MvcResult provisional = get(TOKEN, null);
        assertThat(provisional.getResponse().getStatus()).isEqualTo(200);
        assertThat(provisional.getResponse().getHeader("Cache-Control")).isEqualTo("no-store");
        MockHttpSession session = session(provisional);
        String oldSessionId = session.getId();
        String oldToken = json(provisional).get("token").asString();
        assertProblem(get(ACCOUNT, session), 401, "authentication_required");

        MvcResult login = post(session, oldToken, "application/json", LOGIN_BODY);
        assertThat(login.getResponse().getStatus()).isEqualTo(200);
        assertThat(json(login))
                .isEqualTo(
                        mapper.readTree(
                                """
                {"id":"41","username":"sample-admin","isAdmin":true,"bottiesBalance":150}
                """));
        MockHttpSession authenticatedSession = session(login);
        assertThat(authenticatedSession.getId()).isNotEqualTo(oldSessionId);
        assertProblem(
                post(authenticatedSession, oldToken, "application/json", LOGIN_BODY),
                403,
                "csrf_failed");

        String newToken = json(get(TOKEN, authenticatedSession)).get("token").asString();
        assertThat(newToken).isNotEqualTo(oldToken);
        assertThat(
                        post(authenticatedSession, newToken, "application/json", LOGIN_BODY)
                                .getResponse()
                                .getStatus())
                .isEqualTo(200);
    }

    @Test
    void signsInAtTheBalanceCapWhenARewardIsDue() throws Exception {
        var full = spy(new User(EMAIL, "full", passwords.encode(PASSWORD), Instant.EPOCH));
        doReturn(41L).when(full).getId();
        assertThat(full.tryCreditBotties(Integer.MAX_VALUE - full.getBottiesBalance())).isTrue();
        when(users.lockByLoginEmail(EMAIL)).thenReturn(Optional.of(full));
        when(users.findById(41L)).thenReturn(Optional.of(full));

        var token = get(TOKEN, null);
        var login =
                post(
                        session(token),
                        json(token).get("token").asString(),
                        "application/json",
                        LOGIN_BODY);
        assertThat(login.getResponse().getStatus()).isEqualTo(200);
        assertThat(json(get(ACCOUNT, session(login))).get("bottiesBalance").asInt())
                .isEqualTo(Integer.MAX_VALUE);
        assertThat(full.getLastDailyRewardAt()).isEqualTo(Instant.EPOCH);
    }

    @Test
    void readsTheCurrentAccountAndRejectsBlockedOrMissingAccounts() throws Exception {
        MvcResult provisional = get(TOKEN, null);
        MockHttpSession session =
                session(
                        post(
                                session(provisional),
                                json(provisional).get("token").asString(),
                                "application/json",
                                LOGIN_BODY));
        assertThat(json(get(ACCOUNT, session)).get("isAdmin").asBoolean()).isTrue();

        when(user.isAdmin()).thenReturn(false);
        assertThat(json(get(ACCOUNT, session)).get("isAdmin").asBoolean()).isFalse();

        when(user.isBlocked()).thenReturn(true);
        assertProblem(get(ACCOUNT, session), 403, "access_denied");

        when(users.findById(41L)).thenReturn(Optional.empty());
        assertProblem(get(ACCOUNT, session), 401, "authentication_required");
    }

    @Test
    void reportsTheSameErrorForInvalidAndBlockedCredentials() throws Exception {
        MvcResult provisional = get(TOKEN, null);
        MockHttpSession session = session(provisional);
        String token = json(provisional).get("token").asString();
        MvcResult wrongPassword =
                post(session, token, "application/json", LOGIN_BODY.replace(PASSWORD, "incorrect"));
        assertProblem(wrongPassword, 401, "invalid_credentials");

        MvcResult unknownEmail =
                post(
                        session,
                        token,
                        "application/json",
                        LOGIN_BODY.replace(EMAIL, "unknown@example.test"));
        assertThat(json(unknownEmail)).isEqualTo(json(wrongPassword));

        when(user.isBlocked()).thenReturn(true);
        MvcResult blockedAccount = post(session, token, "application/json", LOGIN_BODY);
        assertThat(json(blockedAccount)).isEqualTo(json(wrongPassword));
        assertProblem(get(ACCOUNT, session), 401, "authentication_required");
    }

    @Test
    void followsTheRequestErrorContract() throws Exception {
        assertProblem(get(ACCOUNT, null), 401, "authentication_required");
        MvcResult unknownSession =
                http.perform(
                                MockMvcRequestBuilders.get("/api/v1" + ACCOUNT)
                                        .cookie(new Cookie("JSESSIONID", "unknown")))
                        .andReturn();
        assertProblem(unknownSession, 401, "authentication_required");
        assertProblem(post(null, null, "application/json", LOGIN_BODY), 403, "csrf_failed");

        MvcResult provisional = get(TOKEN, null);
        MockHttpSession session = session(provisional);
        String token = json(provisional).get("token").asString();
        assertProblem(post(session, "invalid", "application/json", LOGIN_BODY), 403, "csrf_failed");
        assertProblem(
                post(session, token, "text/plain", LOGIN_BODY), 415, "unsupported_media_type");
        assertProblem(post(session, token, null, LOGIN_BODY), 415, "unsupported_media_type");
        assertProblem(post(session, token, "application/json", null), 400, "invalid_request_body");
        assertProblem(post(session, token, "application/json", "{"), 400, "invalid_request_body");
        assertProblem(
                post(session, token, "application/json", LOGIN_BODY + "{}"),
                400,
                "invalid_request_body");
        assertProblem(post(session, token, "application/json", "null"), 422, "validation_failed");
        MvcResult invalid = post(session, token, "application/json", "{\"password\":\"x\"}");
        assertProblem(invalid, 422, "validation_failed");
        assertThat(json(invalid).get("errors").get(0).get("pointer").asString())
                .isEqualTo("/email");
        MvcResult invalidEmail =
                post(
                        session,
                        token,
                        "application/json",
                        LOGIN_BODY.replace(EMAIL, "admin@-example.test"));
        assertProblem(invalidEmail, 422, "validation_failed");
        assertThat(json(invalidEmail).get("errors").get(0).get("code").asString())
                .isEqualTo("invalid_email");
    }

    @Test
    void registersWithoutSigningInOrRotatingTheSession() throws Exception {
        MvcResult provisional = get(TOKEN, null);
        MockHttpSession session = session(provisional);
        String id = session.getId();
        String token = json(provisional).get("token").asString();
        when(users.saveAndFlush(any(User.class)))
                .thenAnswer(
                        call -> {
                            User created = call.getArgument(0);
                            User persisted = spy(created);
                            doReturn(42L).when(persisted).getId();
                            return persisted;
                        });
        MvcResult registered =
                post(REGISTER, session, token, "application/json", REGISTRATION_BODY);
        assertThat(registered.getResponse().getStatus()).isEqualTo(201);
        assertThat(registered.getResponse().getHeader("Location")).isEqualTo("/api/v1/users/42");
        assertThat(registered.getResponse().getHeader("Cache-Control")).isEqualTo("no-store");
        JsonNode account = json(registered);
        assertThat(account.propertyNames())
                .containsExactlyInAnyOrder("id", "username", "isAdmin", "bottiesBalance");
        assertThat(account.get("id").asString()).isEqualTo("42");
        assertThat(account.get("username").asString()).matches("user-[0-9a-f-]{36}");
        assertThat(account.get("isAdmin").asBoolean()).isFalse();
        assertThat(account.get("bottiesBalance").asInt()).isEqualTo(150);
        assertThat(session.getId()).isEqualTo(id);
        assertProblem(get(ACCOUNT, session), 401, "authentication_required");
        assertThat(post(session, token, "application/json", LOGIN_BODY).getResponse().getStatus())
                .isEqualTo(200);
    }

    @Test
    void checksRegistrationCsrfValidationAndConflicts() throws Exception {
        assertProblem(post(REGISTER, null, null, "application/json", "{"), 403, "csrf_failed");
        MvcResult provisional = get(TOKEN, null);
        MockHttpSession session = session(provisional);
        String token = json(provisional).get("token").asString();
        assertProblem(
                post(REGISTER, session, token, "application/json", "{"),
                400,
                "invalid_request_body");
        assertProblem(
                post(REGISTER, session, token, "text/plain", REGISTRATION_BODY),
                415,
                "unsupported_media_type");
        assertField(post(REGISTER, session, token, "application/json", "[]"), "", "invalid_type");
        assertField(post(REGISTER, session, token, "application/json", "{}"), "/email", "required");
        assertField(
                post(
                        REGISTER,
                        session,
                        token,
                        "application/json",
                        REGISTRATION_BODY.replace("new@example.test", "invalid")),
                "/email",
                "invalid_email");
        assertField(
                post(
                        REGISTER,
                        session,
                        token,
                        "application/json",
                        """
                {"email":"new@example.test","password":3,"passwordConfirmation":"3"}
                """),
                "/password",
                "invalid_type");
        assertField(
                post(
                        REGISTER,
                        session,
                        token,
                        "application/json",
                        """
                {"email":"new@example.test","password":" ","passwordConfirmation":"  "}
                """),
                "/passwordConfirmation",
                "password_mismatch");
        assertField(
                post(
                        REGISTER,
                        session,
                        token,
                        "application/json",
                        """
                {"email":"new@example.test","password":" ","passwordConfirmation":" ","isAdmin":true}
                """),
                "/isAdmin",
                "unknown_field");
        verify(users, never()).saveAndFlush(any(User.class));
        when(users.saveAndFlush(any(User.class))).thenThrow(new EmailAlreadyRegisteredException());
        assertProblem(
                post(REGISTER, session, token, "application/json", REGISTRATION_BODY),
                409,
                "email_already_registered");
    }

    @Test
    void patchesOnlyTheSignedInAccountAndReturnsItsPersistedFields() throws Exception {
        when(user.isAdmin()).thenReturn(false);
        MockHttpSession session = signedInSession();
        String token = json(get(TOKEN, session)).get("token").asString();
        assertThat(json(get(ACCOUNT, session)).get("bottiesBalance").asInt()).isEqualTo(150);
        assertProblem(
                patch(session, token, "application/json", "{}"), 415, "unsupported_media_type");
        assertProblem(patch(session, token, MERGE_PATCH, "{"), 400, "invalid_request_body");
        assertField(patch(session, token, MERGE_PATCH, "null"), "", "invalid_type");
        assertField(
                patch(session, token, MERGE_PATCH, "{\"username\":null}"), "/username", "required");
        assertField(
                patch(session, token, MERGE_PATCH, "{\"username\":\"\"}"), "/username", "blank");
        assertField(
                patch(session, token, MERGE_PATCH, "{\"username\":\" \\t \"}"),
                "/username",
                "blank");
        assertField(
                patch(session, token, MERGE_PATCH, "{\"username\":42}"),
                "/username",
                "invalid_type");
        assertField(
                patch(session, token, MERGE_PATCH, "{\"id\":\"42\",\"username\":\"other\"}"),
                "/id",
                "unknown_field");
        assertField(
                patch(session, token, MERGE_PATCH, "{\"a~/b\":42}"), "/a~0~1b", "unknown_field");
        verify(users, never()).lockById(42L);
        assertThat(json(patch(session, token, MERGE_PATCH, "{}")).get("username").asString())
                .isEqualTo("sample-admin");
        doAnswer(
                        call -> {
                            when(user.getUsername()).thenReturn(call.getArgument(0, String.class));
                            return null;
                        })
                .when(user)
                .changeUsername(any(String.class));

        MvcResult updated = patch(session, token, MERGE_PATCH, "{\"username\":\"  new name  \"}");
        assertThat(updated.getResponse().getStatus()).isEqualTo(200);
        assertThat(updated.getResponse().getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(json(updated)).isEqualTo(json(get(ACCOUNT, session)));
        assertThat(json(updated).get("username").asString()).isEqualTo("  new name  ");
        verify(users, times(2)).lockById(41L);
    }

    @Test
    void checksCsrfBeforeProtectedWriteAuthenticationAndBlockedStatus() throws Exception {
        assertProblem(patch(null, null, MERGE_PATCH, "{"), 403, "csrf_failed");
        assertProblem(post(LOGOUT, null, null, null, null), 403, "csrf_failed");
        MvcResult provisional = get(TOKEN, null);
        MockHttpSession anonymous = session(provisional);
        String anonymousToken = json(provisional).get("token").asString();
        assertProblem(
                patch(anonymous, anonymousToken, MERGE_PATCH, "{}"),
                401,
                "authentication_required");
        assertProblem(
                post(LOGOUT, anonymous, anonymousToken, null, null),
                401,
                "authentication_required");

        MockHttpSession session = signedInSession();
        assertProblem(patch(session, "invalid", MERGE_PATCH, "{"), 403, "csrf_failed");
        assertProblem(post(LOGOUT, session, null, null, null), 403, "csrf_failed");
        String validToken = json(get(TOKEN, session)).get("token").asString();
        when(user.isBlocked()).thenReturn(true);
        assertProblem(patch(session, null, MERGE_PATCH, "{"), 403, "csrf_failed");
        assertProblem(patch(session, validToken, MERGE_PATCH, "{"), 403, "access_denied");
        assertProblem(post(LOGOUT, session, validToken, null, null), 403, "access_denied");
        when(users.findById(41L)).thenReturn(Optional.empty());
        assertProblem(
                patch(session, validToken, MERGE_PATCH, "{}"), 401, "authentication_required");
    }

    @Test
    void logoutExpiresTheCurrentSessionAndPreservesAnotherOne() throws Exception {
        MockHttpSession first = signedInSession();
        MockHttpSession second = signedInSession();
        String oldId = first.getId();
        String token = json(get(TOKEN, first)).get("token").asString();
        MvcResult ended =
                perform(
                        MockMvcRequestBuilders.post("/api/v1" + LOGOUT)
                                .secure(true)
                                .header("X-CSRF-TOKEN", token),
                        first);
        var response = ended.getResponse();
        assertThat(response.getStatus()).isEqualTo(204);
        assertThat(response.getContentAsByteArray()).isEmpty();
        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(response.getHeader("Set-Cookie"))
                .startsWith("JSESSIONID=;")
                .contains("Max-Age=0", "Path=/api/v1", "HttpOnly", "SameSite=Lax", "Secure")
                .doesNotContain("Domain=");
        assertThat(first.isInvalid()).isTrue();
        var oldCookie = new Cookie("JSESSIONID", oldId);
        assertProblem(
                http.perform(MockMvcRequestBuilders.get("/api/v1" + ACCOUNT).cookie(oldCookie))
                        .andReturn(),
                401,
                "authentication_required");
        assertProblem(
                http.perform(
                                MockMvcRequestBuilders.post("/api/v1" + LOGOUT)
                                        .cookie(oldCookie)
                                        .header("X-CSRF-TOKEN", token))
                        .andReturn(),
                403,
                "csrf_failed");
        assertThat(get(ACCOUNT, second).getResponse().getStatus()).isEqualTo(200);

        MockHttpSession signedInAgain = signedInSession();
        assertThat(signedInAgain.getId()).isNotEqualTo(oldId);
        String nextToken = json(get(TOKEN, signedInAgain)).get("token").asString();
        assertThat(
                        post(LOGOUT, signedInAgain, nextToken, null, null)
                                .getResponse()
                                .getHeader("Set-Cookie"))
                .doesNotContain("Secure");
    }

    private MockHttpSession signedInSession() throws Exception {
        MvcResult provisional = get(TOKEN, null);
        MvcResult login =
                post(
                        session(provisional),
                        json(provisional).get("token").asString(),
                        "application/json",
                        LOGIN_BODY);
        assertThat(login.getResponse().getStatus()).isEqualTo(200);
        return session(login);
    }

    private MvcResult get(String path, MockHttpSession session) throws Exception {
        return perform(MockMvcRequestBuilders.get("/api/v1" + path), session);
    }

    private MvcResult post(MockHttpSession session, String token, String mediaType, String body)
            throws Exception {
        return post(LOGIN, session, token, mediaType, body);
    }

    private MvcResult post(
            String path, MockHttpSession session, String token, String mediaType, String body)
            throws Exception {
        return write(
                MockMvcRequestBuilders.post("/api/v1" + path), session, token, mediaType, body);
    }

    private MvcResult patch(MockHttpSession session, String token, String mediaType, String body)
            throws Exception {
        return write(
                MockMvcRequestBuilders.patch("/api/v1" + ACCOUNT), session, token, mediaType, body);
    }

    private MvcResult write(
            MockHttpServletRequestBuilder request,
            MockHttpSession session,
            String token,
            String mediaType,
            String body)
            throws Exception {
        if (token != null) {
            request.header("X-CSRF-TOKEN", token);
        }
        if (mediaType != null) {
            request.contentType(mediaType);
        }
        if (body != null) {
            request.content(body);
        }
        return perform(request, session);
    }

    private void assertField(MvcResult result, String pointer, String code) throws Exception {
        assertProblem(result, 422, "validation_failed");
        assertThat(json(result).get("errors").values())
                .anySatisfy(
                        issue -> {
                            assertThat(issue.get("location").asString()).isEqualTo("body");
                            assertThat(issue.get("pointer").asString()).isEqualTo(pointer);
                            assertThat(issue.get("code").asString()).isEqualTo(code);
                        });
    }

    private MvcResult perform(MockHttpServletRequestBuilder request, MockHttpSession session)
            throws Exception {
        if (session != null) {
            request.session(session);
        }
        return http.perform(request).andReturn();
    }

    private JsonNode json(MvcResult result) throws Exception {
        return mapper.readTree(result.getResponse().getContentAsByteArray());
    }

    private MockHttpSession session(MvcResult result) {
        return (MockHttpSession) result.getRequest().getSession(false);
    }

    private void assertProblem(MvcResult result, int status, String code) throws Exception {
        var response = result.getResponse();
        assertThat(response.getStatus())
                .as("response body: %s", response.getContentAsString())
                .isEqualTo(status);
        assertThat(response.getContentType()).contains("application/problem+json");
        assertThat(response.getHeader("Cache-Control")).contains("no-store");
        assertThat(json(result).get("code").asString()).isEqualTo(code);
        assertThat(json(result).get("status").asInt()).isEqualTo(status);
        if (status == 401) {
            assertThat(response.getHeader("WWW-Authenticate")).contains("Session realm=\"BotHub\"");
        }
    }
}
