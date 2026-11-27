package dev.bothub.auth.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import dev.bothub.auth.persistence.User;
import dev.bothub.auth.persistence.UserRepository;
import jakarta.servlet.http.Cookie;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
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
            "spring.data.redis.password="
        })
class AuthenticationHttpTest {
    private static final String LOGIN = "/auth/login";
    private static final String TOKEN = "/auth/csrf-token";
    private static final String ACCOUNT = "/users/me";
    private static final String EMAIL = "ADMIN@example.test";
    private static final String PASSWORD = " sample password ";
    private static final String LOGIN_BODY =
            """
            {"email":"ADMIN@example.test","password":" sample password "}
            """;

    @Autowired private WebApplicationContext context;
    @Autowired private FilterChainProxy securityFilters;
    @Autowired private ObjectMapper mapper;
    @Autowired private PasswordEncoder passwords;
    @MockitoBean private UserRepository users;

    private MockMvc http;
    private User user;

    @BeforeEach
    void accountFixture() {
        http = MockMvcBuilders.webAppContextSetup(context).addFilters(securityFilters).build();
        user = mock(User.class);
        when(user.getId()).thenReturn(41L);
        when(user.getUsername()).thenReturn("sample-admin");
        when(user.isAdmin()).thenReturn(true);
        when(user.getPasswordHash()).thenReturn(passwords.encode(PASSWORD));
        when(users.findByLoginEmail(EMAIL)).thenReturn(Optional.of(user));
        when(users.findById(41L)).thenReturn(Optional.of(user));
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
                {"id":"41","username":"sample-admin","isAdmin":true}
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

    private MvcResult get(String path, MockHttpSession session) throws Exception {
        return perform(MockMvcRequestBuilders.get("/api/v1" + path), session);
    }

    private MvcResult post(MockHttpSession session, String token, String mediaType, String body)
            throws Exception {
        var request = MockMvcRequestBuilders.post("/api/v1" + LOGIN);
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
