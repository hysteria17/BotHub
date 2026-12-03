package dev.bothub.auth.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.bothub.auth.application.Account;
import dev.bothub.auth.application.AccountAuthentication;
import dev.bothub.auth.application.EmailAlreadyRegisteredException;
import dev.bothub.auth.application.PasswordReset;
import dev.bothub.observability.ApiRequestLoggingFilter;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.ObjectMapper;

@EnabledIfEnvironmentVariable(named = "BOTHUB_TEST_JDBC_URL", matches = "jdbc:postgresql:.+")
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = {
            "spring.flyway.create-schemas=true",
            "spring.datasource.hikari.maximum-pool-size=4",
            "spring.data.redis.password=",
            "BOTHUB_PASSWORD_RESET_CONSOLE_ENABLED=true",
            "BOTHUB_PASSWORD_RESET_SIGNING_KEY=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
            "BOTHUB_BOOTSTRAP_ADMIN_EMAIL=seed@example.test",
            "BOTHUB_BOOTSTRAP_ADMIN_PASSWORD=synthetic administrator password"
        })
class AccountPostgresTest {
    private static final String JDBC_URL = System.getenv("BOTHUB_TEST_JDBC_URL");
    private static final String DATABASE_USER = System.getenv("BOTHUB_TEST_POSTGRES_USER");
    private static final String DATABASE_PASSWORD = System.getenv("BOTHUB_TEST_POSTGRES_PASSWORD");
    private static final String SCHEMA = "slice2_" + UUID.randomUUID().toString().replace("-", "");
    private static final String PASSWORD = " synthetic account password ";
    private static final Instant REGISTERED_AT = Instant.parse("2026-01-01T12:00:00Z");
    private static final Instant REWARD_AT = REGISTERED_AT.plus(Duration.ofHours(24));
    private static final String RESET_LINK =
            "Password reset link: http://127.0.0.1:5173/reset-password#token=";
    private static final String NEW_PASSWORD = " synthetic replacement password ";

    @Autowired private AccountAuthentication accounts;
    @Autowired private UserRepository users;
    @Autowired private TransactionTemplate transactions;
    @Autowired private PasswordReset reset;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private WebApplicationContext web;
    @Autowired private FilterChainProxy securityFilters;
    @Autowired private ApiRequestLoggingFilter requestLogging;
    @Autowired private ObjectMapper mapper;
    @MockitoBean private Clock clock;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", () -> JDBC_URL);
        properties.add("spring.datasource.username", () -> DATABASE_USER);
        properties.add("spring.datasource.password", () -> DATABASE_PASSWORD);
        properties.add("spring.flyway.schemas", () -> SCHEMA);
        properties.add("spring.jpa.properties.hibernate.default_schema", () -> SCHEMA);
    }

    @BeforeEach
    void setRegistrationInstant() {
        when(clock.instant()).thenReturn(REGISTERED_AT);
    }

    @AfterAll
    static void dropScratchSchema() throws SQLException {
        try (var connection =
                        DriverManager.getConnection(JDBC_URL, DATABASE_USER, DATABASE_PASSWORD);
                var statement = connection.createStatement()) {
            statement.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
        }
    }

    @Test
    void rejectsOneOfTwoConcurrentRegistrationsForTheSameEmail(CapturedOutput output)
            throws Exception {
        var outcomes =
                concurrently(
                        () -> attemptRegistration("collision@example.test"),
                        () -> attemptRegistration("COLLISION@EXAMPLE.TEST"));

        assertThat(outcomes.first().isPresent()).isNotEqualTo(outcomes.second().isPresent());
        Account created = outcomes.first().orElseGet(outcomes.second()::orElseThrow);
        assertThat(accounts.signIn("Collision@Example.Test", PASSWORD)).isEqualTo(created);
        var stored = users.findById(created.id()).orElseThrow();
        assertThat(stored.getLastDailyRewardAt()).isEqualTo(REGISTERED_AT);
        assertThat(eventCount(output, "account_registered")).isEqualTo(1);
        assertThat(output.getAll())
                .doesNotContain("collision@example.test", "COLLISION@EXAMPLE.TEST");
    }

    @Test
    void skipsRewardsUntilTheFullAmountFits(CapturedOutput output) {
        String email = "balance-cap@example.test";
        var account = accounts.register(email, PASSWORD);
        transactions.executeWithoutResult(
                status -> {
                    var user = users.lockById(account.id()).orElseThrow();
                    assertThat(user.tryCreditBotties(Integer.MAX_VALUE - account.bottiesBalance()))
                            .isTrue();
                });
        when(clock.instant()).thenReturn(REWARD_AT);
        assertThat(accounts.signIn(email, PASSWORD).bottiesBalance()).isEqualTo(Integer.MAX_VALUE);
        transactions.executeWithoutResult(
                status -> users.lockById(account.id()).orElseThrow().spendBotties(49));
        assertThat(accounts.signIn(email, PASSWORD).bottiesBalance())
                .isEqualTo(Integer.MAX_VALUE - 49);
        assertThat(users.findById(account.id()).orElseThrow().getLastDailyRewardAt())
                .isEqualTo(REGISTERED_AT);
        assertThat(eventCount(output, "daily_reward_granted")).isZero();

        transactions.executeWithoutResult(
                status -> users.lockById(account.id()).orElseThrow().spendBotties(1));
        assertThat(accounts.signIn(email, PASSWORD).bottiesBalance()).isEqualTo(Integer.MAX_VALUE);
        assertThat(users.findById(account.id()).orElseThrow().getLastDailyRewardAt())
                .isEqualTo(REWARD_AT);
        assertThat(accounts.signIn(email, PASSWORD).bottiesBalance()).isEqualTo(Integer.MAX_VALUE);
        assertThat(eventCount(output, "daily_reward_granted")).isEqualTo(1);
    }

    @Test
    void grantsOneRewardAcrossTwoConcurrentSignIns(CapturedOutput output) throws Exception {
        String email = "concurrent@example.test";
        Account registered = accounts.register(email, PASSWORD);
        when(clock.instant()).thenReturn(REWARD_AT);

        var signedIn =
                concurrently(
                        () -> accounts.signIn(email, PASSWORD),
                        () -> accounts.signIn("CONCURRENT@example.test", PASSWORD));

        assertThat(signedIn.first().bottiesBalance()).isEqualTo(200);
        assertThat(signedIn.second()).isEqualTo(signedIn.first());
        var stored = users.findById(registered.id()).orElseThrow();
        assertThat(stored.getBottiesBalance()).isEqualTo(200);
        assertThat(stored.getLastDailyRewardAt()).isEqualTo(REWARD_AT);
        assertThat(eventCount(output, "daily_reward_granted")).isEqualTo(1);
    }

    @Test
    void preservesConcurrentUsernameAndRewardChangesAndAllowsSharedUsernames(CapturedOutput output)
            throws Exception {
        String email = "editor@example.test";
        String sharedName = " Shared username ";
        Account editor = accounts.register(email, PASSWORD);
        Account other = accounts.register("another@example.test", PASSWORD);
        assertThat(accounts.updateUsername(other.id(), Optional.of(sharedName)).username())
                .isEqualTo(sharedName);
        when(clock.instant()).thenReturn(REWARD_AT);

        var updated =
                concurrently(
                        () -> accounts.signIn(email, PASSWORD),
                        () -> accounts.updateUsername(editor.id(), Optional.of(sharedName)));

        assertThat(updated.first().bottiesBalance()).isEqualTo(200);
        assertThat(updated.second().username()).isEqualTo(sharedName);
        assertThat(accounts.signIn(email, PASSWORD))
                .isEqualTo(new Account(editor.id(), sharedName, false, 200));
        assertThat(accounts.currentAccount(other.id()).username()).isEqualTo(sharedName);
        assertThat(users.findById(editor.id()).orElseThrow().getLastDailyRewardAt())
                .isEqualTo(REWARD_AT);
        accounts.updateUsername(editor.id(), Optional.of(sharedName));
        accounts.updateUsername(editor.id(), Optional.empty());
        assertThat(eventCount(output, "username_changed")).isEqualTo(2);
        assertThat(output.getAll()).doesNotContain(sharedName, PASSWORD);
    }

    @Test
    void omitsSuccessEventsWhenAccountChangesRollBack(CapturedOutput output) {
        String email = "rollback@example.test";
        Account existing = accounts.register(email, PASSWORD);
        when(clock.instant()).thenReturn(REWARD_AT);

        transactions.executeWithoutResult(
                status -> {
                    accounts.register("transient@example.test", PASSWORD);
                    accounts.signIn(email, PASSWORD);
                    accounts.updateUsername(existing.id(), Optional.of("transient name"));
                    status.setRollbackOnly();
                });

        assertThat(eventCount(output, "account_registered")).isEqualTo(1);
        assertThat(eventCount(output, "daily_reward_granted")).isZero();
        assertThat(eventCount(output, "username_changed")).isZero();
        assertThat(accounts.currentAccount(existing.id())).isEqualTo(existing);
    }

    @Test
    void resetsPasswordThroughHttpAndKeepsExistingSessions(CapturedOutput output) throws Exception {
        String email = "reset-http@example.test";
        var account = accounts.register(email, PASSWORD);
        var http =
                MockMvcBuilders.webAppContextSetup(web)
                        .addFilters(requestLogging, securityFilters)
                        .build();
        var first = login(http, email, PASSWORD);
        var second = login(http, email, PASSWORD);
        var anonymous = csrf(http);
        http.perform(
                        post("/api/v1/auth/password-reset/request")
                                .contentType("application/json")
                                .content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("csrf_failed"));
        String acknowledgment =
                resetPost(http, "request", anonymous, Map.of("email", "unknown@example.test"))
                        .andExpect(status().isAccepted())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        assertThat(output.getOut()).doesNotContain(RESET_LINK);
        String activeAcknowledgment =
                resetPost(
                                http,
                                "request",
                                anonymous,
                                Map.of("email", email.toUpperCase(Locale.ROOT)))
                        .andExpect(status().isAccepted())
                        .andExpect(header().string("Cache-Control", "no-store"))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        assertThat(activeAcknowledgment).isEqualTo(acknowledgment);
        String token = consoleToken(output);
        var body =
                Map.of(
                        "token",
                        token,
                        "password",
                        NEW_PASSWORD,
                        "passwordConfirmation",
                        NEW_PASSWORD);
        resetPost(
                        http,
                        "confirm",
                        anonymous,
                        Map.of(
                                "token",
                                token,
                                "password",
                                NEW_PASSWORD,
                                "passwordConfirmation",
                                PASSWORD))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].code").value("password_mismatch"));
        resetPost(http, "confirm", anonymous, body).andExpect(status().isNoContent());
        resetPost(http, "confirm", anonymous, body)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].code").value("invalid_reset_token"));
        for (var session : new MockHttpSession[] {first, second}) {
            http.perform(get("/api/v1/users/me").session(session))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(Long.toString(account.id())));
        }
        assertThatThrownBy(() -> accounts.signIn(email, PASSWORD))
                .isInstanceOf(BadCredentialsException.class);
        http.perform(get("/api/v1/users/me").session(login(http, email, NEW_PASSWORD)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(Long.toString(account.id())));
        assertThat(output.getAll().lines().filter(line -> !line.startsWith(RESET_LINK)))
                .allSatisfy(line -> assertThat(line).doesNotContain(token, NEW_PASSWORD));
    }

    @Test
    void rejectsTokensWhenAnAccountBecomesIneligible(CapturedOutput output) {
        String email = "reset-ineligible@example.test";
        Account account = accounts.register(email, PASSWORD);
        reset.request(email);
        String token = consoleToken(output);
        jdbc.update("UPDATE " + SCHEMA + ".users SET is_blocked = true WHERE id = ?", account.id());
        reset.request(email);
        assertThat(output.getOut().lines().filter(line -> line.startsWith(RESET_LINK))).hasSize(1);
        assertThat(reset.confirm(token, NEW_PASSWORD)).isFalse();
        jdbc.update(
                "UPDATE " + SCHEMA + ".users SET is_blocked = false, email = ? WHERE id = ?",
                "changed@example.test",
                account.id());
        assertThat(reset.confirm(token, NEW_PASSWORD)).isFalse();
        users.deleteById(account.id());
        assertThat(reset.confirm(token, NEW_PASSWORD)).isFalse();
    }

    @Test
    void preservesLinksOnRollbackAndInvalidatesThemOnCommit(CapturedOutput output)
            throws Exception {
        String email = "reset-race@example.test";
        Account account = accounts.register(email, PASSWORD);
        String originalHash = users.findById(account.id()).orElseThrow().getPasswordHash();
        reset.request(email);
        reset.request(email);
        var tokens =
                output.getOut()
                        .lines()
                        .filter(line -> line.startsWith(RESET_LINK))
                        .map(line -> line.substring(RESET_LINK.length()))
                        .toList();
        assertThat(tokens).hasSize(2);
        String firstToken = tokens.getFirst();
        String secondToken = tokens.getLast();
        transactions.executeWithoutResult(
                status -> {
                    assertThat(reset.confirm(firstToken, NEW_PASSWORD)).isTrue();
                    status.setRollbackOnly();
                });
        assertThat(users.findById(account.id()).orElseThrow().getPasswordHash())
                .isEqualTo(originalHash);
        var outcomes =
                concurrently(
                        () -> reset.confirm(firstToken, NEW_PASSWORD),
                        () -> reset.confirm(secondToken, NEW_PASSWORD));
        assertThat(outcomes.first()).isNotEqualTo(outcomes.second());
        assertThat(reset.confirm(firstToken, PASSWORD)).isFalse();
        assertThat(reset.confirm(secondToken, PASSWORD)).isFalse();
        assertThat(accounts.signIn(email, NEW_PASSWORD).id()).isEqualTo(account.id());
    }

    private MockHttpSession login(MockMvc http, String email, String password) throws Exception {
        var csrf = csrf(http);
        http.perform(
                        post("/api/v1/auth/login")
                                .session(csrf.session())
                                .header("X-CSRF-TOKEN", csrf.token())
                                .contentType("application/json")
                                .content(
                                        mapper.writeValueAsString(
                                                Map.of("email", email, "password", password))))
                .andExpect(status().isOk());
        return csrf.session();
    }

    private Csrf csrf(MockMvc http) throws Exception {
        var result =
                http.perform(get("/api/v1/auth/csrf-token")).andExpect(status().isOk()).andReturn();
        return new Csrf(
                (MockHttpSession) result.getRequest().getSession(false),
                mapper.readTree(result.getResponse().getContentAsByteArray())
                        .get("token")
                        .asString());
    }

    private ResultActions resetPost(
            MockMvc http, String action, Csrf csrf, Map<String, String> body) throws Exception {
        return http.perform(
                post("/api/v1/auth/password-reset/" + action)
                        .session(csrf.session())
                        .header("X-CSRF-TOKEN", csrf.token())
                        .contentType("application/json")
                        .content(mapper.writeValueAsString(body)));
    }

    private static String consoleToken(CapturedOutput output) {
        return output.getOut()
                .lines()
                .filter(line -> line.startsWith(RESET_LINK))
                .map(line -> line.substring(RESET_LINK.length()))
                .findFirst()
                .orElseThrow();
    }

    private record Csrf(MockHttpSession session, String token) {}

    private static long eventCount(CapturedOutput output, String name) {
        return output.getAll().lines().filter(line -> line.contains(name)).count();
    }

    private Optional<Account> attemptRegistration(String email) {
        try {
            return Optional.of(accounts.register(email, PASSWORD));
        } catch (EmailAlreadyRegisteredException error) {
            return Optional.empty();
        }
    }

    private static <T> ConcurrentResults<T> concurrently(Callable<T> first, Callable<T> second)
            throws Exception {
        var start = new CyclicBarrier(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var firstResult =
                    executor.submit(
                            () -> {
                                start.await(5, TimeUnit.SECONDS);
                                return first.call();
                            });
            var secondResult =
                    executor.submit(
                            () -> {
                                start.await(5, TimeUnit.SECONDS);
                                return second.call();
                            });
            return new ConcurrentResults<>(
                    firstResult.get(15, TimeUnit.SECONDS), secondResult.get(15, TimeUnit.SECONDS));
        }
    }

    private record ConcurrentResults<T>(T first, T second) {}
}
