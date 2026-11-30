package dev.bothub.chat.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import dev.bothub.auth.persistence.User;
import dev.bothub.auth.persistence.UserRepository;
import dev.bothub.bot.domain.BotSettings;
import dev.bothub.bot.persistence.Bot;
import dev.bothub.bot.persistence.BotRepository;
import dev.bothub.model.application.ModelOperationException;
import dev.bothub.model.application.ModelOperationException.Failure;
import dev.bothub.model.application.ModelProvider;
import dev.bothub.model.application.ModelProvider.Message;
import dev.bothub.model.domain.ModelSettings;
import dev.bothub.model.domain.ModelSettings.Connection;
import dev.bothub.model.persistence.Model;
import dev.bothub.model.persistence.ModelRepository;
import dev.bothub.observability.ApiRequestLoggingFilter;
import java.net.URI;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@EnabledIfEnvironmentVariable(named = "BOTHUB_TEST_JDBC_URL", matches = "jdbc:postgresql:.+")
@SpringBootTest(
        properties = {
            "spring.flyway.create-schemas=true",
            "spring.datasource.hikari.maximum-pool-size=4",
            "spring.data.redis.password=",
            "BOTHUB_BOOTSTRAP_ADMIN_EMAIL=chat-admin@example.test",
            "BOTHUB_BOOTSTRAP_ADMIN_PASSWORD=synthetic chat administrator password"
        })
class ChatPostgresTest {
    private static final String JDBC_URL = System.getenv("BOTHUB_TEST_JDBC_URL");
    private static final String DATABASE_USER = System.getenv("BOTHUB_TEST_POSTGRES_USER");
    private static final String DATABASE_PASSWORD = System.getenv("BOTHUB_TEST_POSTGRES_PASSWORD");
    private static final String SCHEMA = "chat_" + UUID.randomUUID().toString().replace("-", "");
    private static final String API = "/api/v1";
    private static final String CSRF = API + "/auth/csrf-token";
    private static final String ACCOUNT = API + "/users/me";
    private static final URI FAKE_PROVIDER = URI.create("http://127.0.0.1:11434/unused");

    @Autowired private UserRepository users;
    @Autowired private BotRepository bots;
    @Autowired private ModelRepository models;
    @Autowired private ConversationRepository conversations;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private WebApplicationContext context;
    @Autowired private FilterChainProxy securityFilters;
    @Autowired private ApiRequestLoggingFilter requestLogging;
    @Autowired private ObjectMapper mapper;
    @Autowired private PasswordEncoder passwordEncoder;
    @MockitoSpyBean private ModelProvider provider;

    private MockMvc http;
    private User owner;
    private User other;
    private FixtureSession ownerSession;
    private long bot;
    private long model;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", () -> JDBC_URL);
        properties.add("spring.datasource.username", () -> DATABASE_USER);
        properties.add("spring.datasource.password", () -> DATABASE_PASSWORD);
        properties.add("spring.flyway.schemas", () -> SCHEMA);
        properties.add("spring.jpa.properties.hibernate.default_schema", () -> SCHEMA);
    }

    @BeforeEach
    void fixtures() throws Exception {
        http =
                MockMvcBuilders.webAppContextSetup(context)
                        .addFilters(requestLogging, securityFilters)
                        .build();
        bots.deleteAllInBatch();
        models.deleteAllInBatch();
        owner = fixtureUser("unused password hash");
        other = fixtureUser("unused password hash");
        ownerSession = fixtureSession(owner.getId());
        bot = fixtureBot(owner.getId(), true);
        model = fixtureModel(unique("fixture-model"), FAKE_PROVIDER, "fixture-token", 15);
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
    void scopesHistoryToEachOwnerAndPaginatesModelsAndMessagesByNumericId() throws Exception {
        doReturn("<assistant markup>").when(provider).complete(any(), any());
        long secondModel = fixtureModel(unique("second-model"), FAKE_PROVIDER, "hidden-token", 9);
        var firstPage =
                json(
                        http.perform(
                                        get(API + "/chat-models")
                                                .param("pageSize", "1")
                                                .session(ownerSession.session()))
                                .andReturn());
        assertThat(firstPage.get("hasNext").asBoolean()).isTrue();
        assertThat(firstPage.get("items").get(0).get("id").asString())
                .isEqualTo(Long.toString(model));
        assertThat(firstPage.get("items").get(0).propertyNames())
                .containsExactlyInAnyOrder("id", "name", "requestCostBotties");
        assertThat(firstPage.get("items").get(0).get("requestCostBotties").asInt()).isEqualTo(15);
        var modelPage =
                json(
                        http.perform(
                                        get(API + "/chat-models")
                                                .param("page", "1")
                                                .param("pageSize", "1")
                                                .session(ownerSession.session()))
                                .andReturn());
        assertThat(modelPage.get("items").get(0).get("id").asString())
                .isEqualTo(Long.toString(secondModel));
        assertThat(modelPage.get("items").get(0).get("requestCostBotties").asInt()).isEqualTo(9);
        assertThat(modelPage.get("hasNext").asBoolean()).isFalse();

        assertThat(history(ownerSession, bot).get("conversation").isNull()).isTrue();
        assertThat(conversations.count()).isZero();
        var first = ok(send(ownerSession, bot, model, " first "));
        var second = ok(send(ownerSession, bot, null, "second"));
        assertThat(first.get("conversation")).isEqualTo(second.get("conversation"));
        var ordered =
                List.of(
                        first.get("userMessage"),
                        first.get("assistantMessage"),
                        second.get("userMessage"),
                        second.get("assistantMessage"));
        for (int page = 0; page < ordered.size(); page++) {
            var result = history(ownerSession, bot, page, 1).get("messages");
            assertThat(result.get("hasNext").asBoolean()).isEqualTo(page < ordered.size() - 1);
            assertThat(result.get("items").get(0)).isEqualTo(ordered.get(page));
        }
        assertThat(
                        history(ownerSession, bot, Integer.MAX_VALUE, 100)
                                .get("messages")
                                .get("items")
                                .isEmpty())
                .isTrue();
        assertThat(history(ownerSession, bot).toString())
                .doesNotContain("private prompt", "fixture-token", "apiBaseUrl");
        var administrator =
                users.findAll().stream().filter(User::isAdmin).findFirst().orElseThrow();
        for (long userId : List.of(other.getId(), administrator.getId())) {
            var outsider = fixtureSession(userId);
            assertThat(history(outsider, bot).get("conversation").isNull()).isTrue();
            ok(send(outsider, bot, model, "Other conversation"));
            assertThat(history(outsider, bot).get("messages").get("items").size()).isEqualTo(2);
        }
        assertThat(history(ownerSession, bot).get("messages").get("items").size()).isEqualTo(4);
        assertThat(balance(ownerSession)).isEqualTo(120);
    }

    @Test
    void rejectsMissingUnpublishedAndIneligibleSendsBeforeCallingProviders() throws Exception {
        long hidden = fixtureBot(owner.getId(), false);
        for (long unavailable : List.of(hidden, Long.MAX_VALUE)) {
            problem(read(ownerSession, unavailable, 0, 25), 404, "bot_not_found");
            problem(send(ownerSession, unavailable, model, "Test"), 404, "bot_not_found");
        }
        problem(send(ownerSession, bot, null, "Test"), 409, "model_selection_required");
        problem(send(ownerSession, bot, Long.MAX_VALUE, "Test"), 409, "model_unavailable");
        assertThat(conversations.count()).isZero();
        verify(provider, times(0)).complete(any(), any());
    }

    @Test
    void chargesPaidRepliesAndAllowsFreeRepliesAtZeroBalance() throws Exception {
        long paid = fixtureModel(unique("paid"), FAKE_PROVIDER, "", 5);
        long exact = fixtureModel(unique("exact"), FAKE_PROVIDER, "", 145);
        long free = fixtureModel(unique("free"), FAKE_PROVIDER, "", 0);
        doReturn("reply").when(provider).complete(any(), any());

        assertCharge(ok(send(ownerSession, bot, paid, "First")), 5, 145);
        assertThat(balance(ownerSession)).isEqualTo(145);
        var prior = history(ownerSession, bot);
        long tooExpensive = fixtureModel(unique("expensive"), FAKE_PROVIDER, "", 146);
        problem(send(ownerSession, bot, tooExpensive, "Rejected"), 409, "insufficient_botties");
        assertThat(history(ownerSession, bot)).isEqualTo(prior);
        assertThat(balance(ownerSession)).isEqualTo(145);
        verify(provider, times(1)).complete(any(), any());

        assertCharge(ok(send(ownerSession, bot, exact, "Exact")), 145, 0);
        assertCharge(ok(send(ownerSession, bot, free, "Free")), 0, 0);
        assertThat(balance(ownerSession)).isZero();
        assertThat(history(ownerSession, bot).get("messages").get("items").size()).isEqualTo(6);
    }

    @Test
    void savesFailureAndTimeoutAndUsesLatestPromptAndSettingsOnTheNextSend() throws Exception {
        String userText = "  first 😀\n ";
        doAnswer(
                        call -> {
                            assertThat(call.<List<Message>>getArgument(1))
                                    .containsExactly(
                                            new Message("system", "private prompt"),
                                            new Message("user", userText));
                            throw new ModelOperationException(Failure.PROVIDER_ERROR);
                        })
                .when(provider)
                .complete(any(), any());
        problem(send(ownerSession, bot, model, userText), 502, "model_provider_error");
        assertThat(balance(ownerSession)).isEqualTo(150);

        var changed = bots.findById(bot).orElseThrow();
        var old = changed.settings();
        changed.update(
                new BotSettings(
                        old.name(), old.description(), "updated prompt", old.type(), null, true));
        bots.save(changed);
        var updated = models.findById(model).orElseThrow();
        updated.update(
                new ModelSettings(
                        new Connection(FAKE_PROVIDER, "new-token", "renamed-model"),
                        7,
                        null,
                        null));
        models.save(updated);

        doAnswer(
                        call -> {
                            assertThat(call.<Connection>getArgument(0).apiToken())
                                    .isEqualTo("new-token");
                            assertThat(call.<List<Message>>getArgument(1))
                                    .containsExactly(
                                            new Message("system", "updated prompt"),
                                            new Message("user", userText),
                                            new Message("user", "second"));
                            throw new ModelOperationException(Failure.PROVIDER_TIMEOUT);
                        })
                .when(provider)
                .complete(any(), any());
        problem(send(ownerSession, bot, null, "second"), 504, "model_provider_timeout");
        assertThat(balance(ownerSession)).isEqualTo(150);
        var failed = history(ownerSession, bot).get("messages").get("items");
        assertThat(failed.size()).isEqualTo(2);
        assertThat(failed.get(0).get("content").asString()).isEqualTo(userText);
        assertThat(failed.get(0).get("modelId").isNull()).isTrue();
        assertThat(failed.get(0).get("modelName").isNull()).isTrue();
        assertThat(failed.get(1).get("content").asString()).isEqualTo("second");

        doAnswer(
                        call -> {
                            assertThat(call.<List<Message>>getArgument(1))
                                    .containsExactly(
                                            new Message("system", "updated prompt"),
                                                    new Message("user", userText),
                                            new Message("user", "second"),
                                                    new Message("user", "third"));
                            return "Successful reply";
                        })
                .when(provider)
                .complete(any(), any());
        var reply = ok(send(ownerSession, bot, null, "third")).get("assistantMessage");
        assertThat(reply.get("modelName").asString()).isEqualTo("renamed-model");
        assertThat(reply.get("createdAt").asString()).endsWith("Z");
        assertThat(history(ownerSession, bot).get("messages").get("items").get(3)).isEqualTo(reply);
        assertThat(balance(ownerSession)).isEqualTo(143);
    }

    @Test
    void commitsBeforeCallingProviderAndRejectsAConcurrentFirstSendForTheSamePair()
            throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        doAnswer(
                        call -> {
                            assertThat(
                                            org.springframework.transaction.support
                                                    .TransactionSynchronizationManager
                                                    .isActualTransactionActive())
                                    .isFalse();
                            var context = call.<List<Message>>getArgument(1);
                            if (context.getLast().content().equals("hold")) {
                                entered.countDown();
                                assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
                            }
                            return "reply";
                        })
                .when(provider)
                .complete(any(), any());

        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var sending = pool.submit(() -> send(ownerSession, bot, model, "hold"));
            try {
                assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
                var pending = history(ownerSession, bot).get("messages").get("items");
                assertThat(pending.size()).isEqualTo(1);
                assertThat(pending.get(0).get("content").asString()).isEqualTo("hold");
                assertThat(sending.isDone()).isFalse();
                problem(send(ownerSession, bot, model, "overlap"), 409, "chat_send_in_progress");
                ok(send(fixtureSession(other.getId()), bot, model, "independent"));
                assertThat(conversations.count()).isEqualTo(2);
            } finally {
                release.countDown();
            }
            var sent = ok(sending.get(10, TimeUnit.SECONDS));
            assertCharge(sent, 15, 135);
            assertThat(history(ownerSession, bot).get("messages").get("items").get(1))
                    .isEqualTo(sent.get("assistantMessage"));
            verify(provider, times(2)).complete(any(), any());
        }
    }

    @Test
    void pendingSendsHoldFundsAcrossBotsAndProviderFailureReleasesTheHold() throws Exception {
        jdbc.update("UPDATE " + SCHEMA + ".users SET botties_balance=10 WHERE id=?", owner.getId());
        long secondBot = fixtureBot(owner.getId(), true);
        long seven = fixtureModel(unique("seven"), FAKE_PROVIDER, "", 7);
        long four = fixtureModel(unique("four"), FAKE_PROVIDER, "", 4);
        var pending = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        doAnswer(
                        call -> {
                            if (call.<List<Message>>getArgument(1)
                                    .getLast()
                                    .content()
                                    .equals("hold")) {
                                pending.countDown();
                                assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
                                throw new ModelOperationException(Failure.PROVIDER_ERROR);
                            }
                            return "reply";
                        })
                .when(provider)
                .complete(any(), any());

        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = pool.submit(() -> send(ownerSession, bot, seven, "hold"));
            try {
                assertThat(pending.await(10, TimeUnit.SECONDS)).isTrue();
                assertThat(balance(ownerSession)).isEqualTo(10);
                problem(
                        send(ownerSession, secondBot, four, "Rejected"),
                        409,
                        "insufficient_botties");
                assertThat(history(ownerSession, secondBot).get("conversation").isNull()).isTrue();
                verify(provider, times(1)).complete(any(), any());
            } finally {
                release.countDown();
            }
            problem(first.get(10, TimeUnit.SECONDS), 502, "model_provider_error");
        }
        assertThat(history(ownerSession, bot).get("messages").get("items").size()).isEqualTo(1);
        assertThat(balance(ownerSession)).isEqualTo(10);
        assertCharge(ok(send(ownerSession, secondBot, four, "Try again")), 4, 6);
    }

    @Test
    void overlappingRepliesUseCapturedPricesAndPreserveAConcurrentReward() throws Exception {
        String email = unique("reward") + "@example.test";
        String password = "synthetic reward test password";
        var user =
                users.save(
                        new User(
                                email,
                                "Reward fixture",
                                passwordEncoder.encode(password),
                                Instant.now().minusSeconds(90000)));
        var session = fixtureSession(user.getId());
        long secondBot = fixtureBot(user.getId(), true);
        long secondModel = fixtureModel(unique("second"), FAKE_PROVIDER, "", 20);
        var firstPending = new CountDownLatch(1);
        var secondPending = new CountDownLatch(1);
        var releaseFirst = new CountDownLatch(1);
        var releaseSecond = new CountDownLatch(1);
        doAnswer(
                        call -> {
                            String text = call.<List<Message>>getArgument(1).getLast().content();
                            switch (text) {
                                case "first" -> {
                                    firstPending.countDown();
                                    assertThat(releaseFirst.await(10, TimeUnit.SECONDS)).isTrue();
                                }
                                case "second" -> {
                                    secondPending.countDown();
                                    assertThat(releaseSecond.await(10, TimeUnit.SECONDS)).isTrue();
                                }
                                default -> {}
                            }
                            return "reply to " + text;
                        })
                .when(provider)
                .complete(any(), any());

        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            try {
                var first = pool.submit(() -> send(session, bot, model, "first"));
                assertThat(firstPending.await(10, TimeUnit.SECONDS)).isTrue();
                var second = pool.submit(() -> send(session, secondBot, secondModel, "second"));
                assertThat(secondPending.await(10, TimeUnit.SECONDS)).isTrue();
                jdbc.update(
                        "UPDATE " + SCHEMA + ".models SET request_cost_botties=25 WHERE id=?",
                        model);
                var login =
                        ok(
                                write(
                                        anonymousSession(),
                                        post(API + "/auth/login"),
                                        credentials(email, password)));
                assertThat(login.get("bottiesBalance").asInt()).isEqualTo(200);

                releaseSecond.countDown();
                assertCharge(ok(second.get(10, TimeUnit.SECONDS)), 20, 180);
                assertThat(first.isDone()).isFalse();
                releaseFirst.countDown();
                assertCharge(ok(first.get(10, TimeUnit.SECONDS)), 15, 165);
            } finally {
                releaseSecond.countDown();
                releaseFirst.countDown();
            }
        }
        assertThat(balance(session)).isEqualTo(165);
        assertCharge(ok(send(session, bot, null, "next")), 25, 140);
        assertThat(balance(session)).isEqualTo(140);
        verify(provider, times(3)).complete(any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"delete-model", "delete-bot", "unpublish-bot"})
    void handlesChangesWhileAwaitingTheProvider(String change) throws Exception {
        String modelName = models.findById(model).orElseThrow().settings().connection().name();
        doReturn("earlier reply").when(provider).complete(any(), any());
        ok(send(ownerSession, bot, model, "previous"));
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        doAnswer(
                        call -> {
                            entered.countDown();
                            assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
                            return "in-flight reply";
                        })
                .when(provider)
                .complete(any(), any());

        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var sending = pool.submit(() -> send(ownerSession, bot, null, "in flight"));
            try {
                assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
                switch (change) {
                    case "delete-model" -> models.deleteById(model);
                    case "delete-bot" -> bots.deleteById(bot);
                    case "unpublish-bot" ->
                            jdbc.update(
                                    "UPDATE " + SCHEMA + ".bots SET published=false WHERE id=?",
                                    bot);
                    default -> throw new AssertionError(change);
                }
            } finally {
                release.countDown();
            }
            var result = sending.get(10, TimeUnit.SECONDS);
            if (change.equals("delete-bot")) {
                problem(result, 404, "bot_not_found");
                assertThat(conversations.count()).isZero();
                assertThat(messageCount()).isZero();
                assertThat(balance(ownerSession)).isEqualTo(135);
                long nextBot = fixtureBot(owner.getId(), true);
                long exactFunds = fixtureModel(unique("exact"), FAKE_PROVIDER, "", 135);
                assertCharge(
                        ok(send(ownerSession, nextBot, exactFunds, "Spend released funds")),
                        135,
                        0);
            } else if (change.equals("unpublish-bot")) {
                assertCharge(ok(result), 15, 120);
                assertThat(ok(result).get("assistantMessage").get("content").asString())
                        .isEqualTo("in-flight reply");
                problem(read(ownerSession, bot, 0, 25), 404, "bot_not_found");
                problem(send(ownerSession, bot, model, "blocked"), 404, "bot_not_found");
                assertThat(messageCount()).isEqualTo(4);
            } else {
                var sent = ok(result);
                assertCharge(sent, 15, 120);
                assertThat(sent.get("conversation").get("modelId").isNull()).isTrue();
                assertThat(sent.get("assistantMessage").get("modelId").isNull()).isTrue();
                var rows = history(ownerSession, bot).get("messages").get("items");
                for (int index : List.of(1, 3)) {
                    assertThat(rows.get(index).get("modelId").isNull()).isTrue();
                    assertThat(rows.get(index).get("modelName").asString()).isEqualTo(modelName);
                }
                long replacement = fixtureModel(modelName, FAKE_PROVIDER, "", 0);
                assertThat(replacement).isNotEqualTo(model);
                problem(
                        send(ownerSession, bot, null, "choose again"),
                        409,
                        "model_selection_required");
                problem(send(ownerSession, bot, model, "old ID"), 409, "model_unavailable");
                assertThat(
                                ok(send(ownerSession, bot, replacement, "new ID"))
                                        .get("conversation")
                                        .get("modelId")
                                        .asString())
                        .isEqualTo(Long.toString(replacement));
            }
        }
    }

    @Test
    void enforcesUniquePairsAndRolesAndCascadesFromUsers() throws Exception {
        doReturn("fixture reply").when(provider).complete(any(), any());
        var chat =
                ok(send(ownerSession, bot, model, "owner")).get("conversation").get("id").asLong();
        ok(send(fixtureSession(other.getId()), bot, model, "other"));
        assertThatThrownBy(
                        () ->
                                jdbc.update(
                                        "INSERT INTO "
                                                + SCHEMA
                                                + ".conversations(user_id, bot_id) VALUES (?, ?)",
                                        owner.getId(),
                                        bot))
                .isInstanceOf(DataIntegrityViolationException.class);
        for (String role : List.of("system", "assistant")) {
            assertThatThrownBy(
                            () ->
                                    jdbc.update(
                                            "INSERT INTO "
                                                    + SCHEMA
                                                    + ".messages(conversation_id, role, content) VALUES (?, ?, ?)",
                                            chat,
                                            role,
                                            "fixture"))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
        users.deleteById(other.getId());
        assertThat(conversations.count()).isEqualTo(1);
        assertThat(messageCount()).isEqualTo(2);
        users.deleteById(owner.getId());
        assertThat(conversations.count()).isZero();
        assertThat(messageCount()).isZero();
    }

    @Test
    void doesNotReportSuccessWhenTheAssistantTransactionFailsAtCommit() throws Exception {
        jdbc.execute(
                """
                CREATE FUNCTION %1$s.refuse_reply() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    IF NEW.content = 'synthetic deferred rejection' THEN
                        RAISE EXCEPTION 'synthetic deferred rejection';
                    END IF;
                    RETURN NEW;
                END;
                $$
                """
                        .formatted(SCHEMA));
        jdbc.execute(
                """
                CREATE CONSTRAINT TRIGGER refuse_reply AFTER INSERT ON %1$s.messages
                DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION %1$s.refuse_reply()
                """
                        .formatted(SCHEMA));
        doReturn("synthetic deferred rejection").when(provider).complete(any(), any());
        problem(send(ownerSession, bot, model, "user survives"), 500, "internal_error");
        assertThat(history(ownerSession, bot).get("messages").get("items").size()).isEqualTo(1);
        assertThat(balance(ownerSession)).isEqualTo(150);
        doReturn("reply after rollback").when(provider).complete(any(), any());
        long exactFunds = fixtureModel(unique("exact"), FAKE_PROVIDER, "", 150);
        assertCharge(ok(send(ownerSession, bot, exactFunds, "retry slot")), 150, 0);
        assertThat(messageCount()).isEqualTo(3);
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "BOTHUB_TEST_OLLAMA_MODEL", matches = ".+")
    void completesThePaidReleaseFlowThroughTheExistingOllama() throws Exception {
        String tag = System.getenv("BOTHUB_TEST_OLLAMA_MODEL");
        var admin = anonymousSession();
        var adminLogin =
                ok(
                        write(
                                admin,
                                post(API + "/auth/login"),
                                credentials(
                                        "chat-admin@example.test",
                                        "synthetic chat administrator password")));
        assertThat(adminLogin.get("isAdmin").asBoolean()).isTrue();
        admin = new FixtureSession(admin.session(), csrf(admin.session()));
        var modelSettings =
                mapper.createObjectNode()
                        .put("apiBaseUrl", "http://127.0.0.1:11434/v1")
                        .put("apiToken", "")
                        .put("name", tag);
        assertThat(
                        ok(write(
                                        admin,
                                        post(API + "/models/test-connection"),
                                        modelSettings.toString()))
                                .get("connected")
                                .asBoolean())
                .isTrue();
        long ollama =
                created(
                                write(
                                        admin,
                                        post(API + "/models"),
                                        modelSettings.put("requestCostBotties", 5).toString()))
                        .get("id")
                        .asLong();

        String botName = unique("paid-release-bot");
        String botBody =
                mapper.createObjectNode()
                        .put("name", botName)
                        .put("description", "Synthetic release fixture")
                        .put(
                                "metaPrompt",
                                "You are a helpful assistant. Reply in one short sentence.")
                        .put("type", "Professional")
                        .toString();
        var createdBot = created(write(admin, post(API + "/bots"), botBody));
        long publishedBot = createdBot.get("id").asLong();
        assertThat(createdBot.get("published").asBoolean()).isFalse();
        var publication =
                http.perform(
                                patch(API + "/bots/" + publishedBot)
                                        .session(admin.session())
                                        .header("X-CSRF-TOKEN", admin.csrf())
                                        .contentType("application/merge-patch+json")
                                        .content("{\"published\":true}"))
                        .andReturn();
        assertThat(ok(publication).get("published").asBoolean()).isTrue();
        var search = ok(http.perform(get(API + "/catalog/bots").param("q", botName)).andReturn());
        assertThat(search.get("items").size()).isEqualTo(1);
        assertThat(search.get("items").get(0).get("id").asLong()).isEqualTo(publishedBot);
        assertThat(
                        ok(http.perform(get(API + "/catalog/bots/" + publishedBot)).andReturn())
                                .get("name")
                                .asString())
                .isEqualTo(botName);

        String password = "synthetic chat integration password";
        String email = unique("chat-login") + "@example.test";
        var guest = anonymousSession();
        var registration =
                mapper.createObjectNode()
                        .put("email", email)
                        .put("password", password)
                        .put("passwordConfirmation", password)
                        .toString();
        assertThat(
                        created(write(guest, post(API + "/auth/register"), registration))
                                .get("bottiesBalance")
                                .asInt())
                .isEqualTo(150);
        var login = ok(write(guest, post(API + "/auth/login"), credentials(email, password)));
        assertThat(login.get("bottiesBalance").asInt()).isEqualTo(150);
        var signedIn = new FixtureSession(guest.session(), csrf(guest.session()));
        var options =
                ok(http.perform(get(API + "/chat-models").session(signedIn.session())).andReturn());
        assertThat(options.get("items"))
                .anySatisfy(
                        option -> {
                            assertThat(option.get("id").asLong()).isEqualTo(ollama);
                            assertThat(option.get("requestCostBotties").asInt()).isEqualTo(5);
                        });

        var first = ok(send(signedIn, publishedBot, ollama, "Say hello in one short sentence."));
        assertCharge(first, 5, 145);
        assertThat(balance(signedIn)).isEqualTo(145);
        var second = ok(send(signedIn, publishedBot, null, "Say goodbye in one short sentence."));
        assertCharge(second, 5, 140);
        var reopened = history(signedIn, publishedBot);
        assertThat(reopened.get("conversation").get("modelId").asString())
                .isEqualTo(Long.toString(ollama));
        var history = reopened.get("messages").get("items");
        assertThat(history.size()).isEqualTo(4);
        assertThat(history.get(0)).isEqualTo(first.get("userMessage"));
        assertThat(history.get(1)).isEqualTo(first.get("assistantMessage"));
        assertThat(history.get(2)).isEqualTo(second.get("userMessage"));
        assertThat(history.get(3)).isEqualTo(second.get("assistantMessage"));
        for (int reply : List.of(1, 3)) {
            assertThat(history.get(reply).get("modelName").asString()).isEqualTo(tag);
            assertThat(history.get(reply).get("content").asString()).isNotBlank();
        }
        assertThat(balance(signedIn)).isEqualTo(140);
        var logout =
                http.perform(
                                post(API + "/auth/logout")
                                        .session(signedIn.session())
                                        .header("X-CSRF-TOKEN", signedIn.csrf()))
                        .andReturn();
        assertThat(logout.getResponse().getStatus()).isEqualTo(204);
        assertThat(signedIn.session().isInvalid()).isTrue();
    }

    private static void assertCharge(JsonNode response, int amount, int balance) {
        assertThat(response.get("chargedBotties").asInt()).isEqualTo(amount);
        assertThat(response.get("bottiesBalance").asInt()).isEqualTo(balance);
    }

    private String credentials(String email, String password) {
        return mapper.createObjectNode().put("email", email).put("password", password).toString();
    }

    private FixtureSession anonymousSession() throws Exception {
        var session = new MockHttpSession();
        return new FixtureSession(session, csrf(session));
    }

    private MvcResult write(
            FixtureSession session, MockHttpServletRequestBuilder request, String body)
            throws Exception {
        return http.perform(
                        request.session(session.session())
                                .header("X-CSRF-TOKEN", session.csrf())
                                .contentType("application/json")
                                .content(body))
                .andReturn();
    }

    private JsonNode created(MvcResult result) throws Exception {
        assertThat(result.getResponse().getStatus())
                .withFailMessage(result.getResponse().getContentAsString())
                .isEqualTo(201);
        return json(result);
    }

    private User fixtureUser(String hash) {
        return users.save(
                new User(
                        unique("chat-user") + "@example.test",
                        "Chat fixture",
                        hash,
                        Instant.now()));
    }

    private long fixtureBot(long ownerId, boolean published) {
        var settings =
                new BotSettings(
                        unique("fixture-bot"),
                        "Synthetic description",
                        "private prompt",
                        "Professional",
                        null,
                        published);
        var fixture = new Bot(ownerId, settings);
        fixture.update(settings);
        return Long.parseLong(bots.save(fixture).details().id());
    }

    private long fixtureModel(String name, URI url, String token, int cost) {
        return models.save(
                        new Model(
                                new ModelSettings(
                                        new Connection(url, token, name), cost, null, null)))
                .getId();
    }

    private static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID();
    }

    private FixtureSession fixtureSession(long userId) throws Exception {
        var session = new MockHttpSession();
        session.setAttribute(
                HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
                new SecurityContextImpl(
                        UsernamePasswordAuthenticationToken.authenticated(
                                userId, null, List.of())));
        return new FixtureSession(session, csrf(session));
    }

    private String csrf(MockHttpSession session) throws Exception {
        return ok(http.perform(get(CSRF).session(session)).andReturn()).get("token").asString();
    }

    private int balance(FixtureSession session) throws Exception {
        return ok(http.perform(get(ACCOUNT).session(session.session())).andReturn())
                .get("bottiesBalance")
                .asInt();
    }

    private int messageCount() {
        return jdbc.queryForObject("SELECT count(*) FROM " + SCHEMA + ".messages", Integer.class);
    }

    private MvcResult send(FixtureSession session, long botId, Long modelId, String text)
            throws Exception {
        var body = mapper.createObjectNode().put("content", text);
        if (modelId != null) {
            body.put("modelId", modelId.toString());
        }
        return http.perform(
                        post(current(botId) + "/messages")
                                .session(session.session())
                                .header("X-CSRF-TOKEN", session.csrf())
                                .contentType("application/json")
                                .content(body.toString()))
                .andReturn();
    }

    private JsonNode history(FixtureSession session, long botId) throws Exception {
        return history(session, botId, 0, 25);
    }

    private JsonNode history(FixtureSession session, long botId, int page, int size)
            throws Exception {
        return ok(read(session, botId, page, size));
    }

    private MvcResult read(FixtureSession session, long botId, int page, int size)
            throws Exception {
        return http.perform(
                        get(current(botId))
                                .session(session.session())
                                .param("page", Integer.toString(page))
                                .param("pageSize", Integer.toString(size)))
                .andReturn();
    }

    private static String current(long botId) {
        return API + "/bots/" + botId + "/conversations/current";
    }

    private JsonNode ok(MvcResult result) throws Exception {
        assertThat(result.getResponse().getStatus())
                .withFailMessage(result.getResponse().getContentAsString())
                .isEqualTo(200);
        return json(result);
    }

    private void problem(MvcResult result, int status, String code) throws Exception {
        assertThat(result.getResponse().getStatus())
                .withFailMessage(result.getResponse().getContentAsString())
                .isEqualTo(status);
        assertThat(json(result).get("code").asString()).isEqualTo(code);
    }

    private JsonNode json(MvcResult result) throws Exception {
        return mapper.readTree(result.getResponse().getContentAsByteArray());
    }

    private record FixtureSession(MockHttpSession session, String csrf) {}
}
