package dev.bothub.payment.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import dev.bothub.auth.application.AccountAuthentication;
import dev.bothub.auth.persistence.BootstrapAdministrator;
import dev.bothub.auth.persistence.User;
import dev.bothub.auth.persistence.UserRepository;
import dev.bothub.bot.domain.BotSettings;
import dev.bothub.bot.persistence.Bot;
import dev.bothub.bot.persistence.BotRepository;
import dev.bothub.chat.application.ChatSender;
import dev.bothub.model.application.ModelProvider;
import dev.bothub.model.domain.ModelSettings;
import dev.bothub.model.domain.ModelSettings.Connection;
import dev.bothub.model.persistence.Model;
import dev.bothub.model.persistence.ModelRepository;
import dev.bothub.observability.ApiRequestLoggingFilter;
import dev.bothub.payment.application.BottiePackages;
import dev.bothub.payment.application.CardFields;
import dev.bothub.payment.application.PaymentFailure;
import dev.bothub.payment.application.Payments;
import dev.bothub.payment.application.Payments.PurchaseResult;
import java.net.URI;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.flywaydb.core.Flyway;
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
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@EnabledIfEnvironmentVariable(named = "BOTHUB_TEST_JDBC_URL", matches = "jdbc:postgresql:.+")
@SpringBootTest(
        properties = {
            "spring.flyway.create-schemas=true",
            "spring.datasource.hikari.maximum-pool-size=5",
            "spring.data.redis.password=",
            "BOTHUB_BOOTSTRAP_ADMIN_EMAIL=payments-admin@example.test",
            "BOTHUB_BOOTSTRAP_ADMIN_PASSWORD=synthetic payment administrator password"
        })
class PaymentPostgresTest {
    private static final String JDBC_URL = System.getenv("BOTHUB_TEST_JDBC_URL");
    private static final String DATABASE_USER = System.getenv("BOTHUB_TEST_POSTGRES_USER");
    private static final String DATABASE_PASSWORD = System.getenv("BOTHUB_TEST_POSTGRES_PASSWORD");
    private static final String SCHEMA =
            "payments_" + UUID.randomUUID().toString().replace("-", "");
    private static final String UPGRADE_SCHEMA = SCHEMA + "_upgrade";
    private static final String CARDS = "/api/v1/payment-cards";
    private static final String PURCHASES = "/api/v1/bottie-purchases";
    private static final String ACCOUNT = "/api/v1/users/me";
    private static final String JSON = "application/json";
    private static final String MERGE_PATCH = "application/merge-patch+json";
    private static final String PASSWORD = "synthetic user login password";
    private static final String UPGRADE_ADMIN = "upgrade-admin@example.test";

    @Autowired private UserRepository users;
    @Autowired private BotRepository bots;
    @Autowired private ModelRepository models;
    @Autowired private Payments payments;
    @Autowired private AccountAuthentication accounts;
    @Autowired private ChatSender chat;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PasswordEncoder passwords;
    @Autowired private PlatformTransactionManager transactions;
    @Autowired private WebApplicationContext context;
    @Autowired private FilterChainProxy security;
    @Autowired private ApiRequestLoggingFilter logging;
    @Autowired private ObjectMapper mapper;
    @MockitoBean private ModelProvider provider;

    private MockMvc http;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", () -> JDBC_URL);
        properties.add("spring.datasource.username", () -> DATABASE_USER);
        properties.add("spring.datasource.password", () -> DATABASE_PASSWORD);
        properties.add("spring.flyway.schemas", () -> SCHEMA);
        properties.add("spring.jpa.properties.hibernate.default_schema", () -> SCHEMA);
    }

    @BeforeEach
    void mvc() {
        http = MockMvcBuilders.webAppContextSetup(context).addFilters(logging, security).build();
    }

    @AfterAll
    static void dropSchemas() throws SQLException {
        try (var connection =
                        DriverManager.getConnection(JDBC_URL, DATABASE_USER, DATABASE_PASSWORD);
                var statement = connection.createStatement()) {
            statement.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
            statement.execute("DROP SCHEMA IF EXISTS " + UPGRADE_SCHEMA + " CASCADE");
        }
    }

    @Test
    void upgradesV4PreservingAccountsAndEnforcesRequiredFieldsAndOwnerCascade() {
        assertThat(flyway("4").migrate().migrationsExecuted).isEqualTo(4);
        jdbc.update(
                "UPDATE " + UPGRADE_SCHEMA + ".users SET botties_balance=650 WHERE email=?",
                UPGRADE_ADMIN);
        assertThat(flyway("5").migrate().migrationsExecuted).isEqualTo(1);
        long owner =
                jdbc.queryForObject(
                        "SELECT id FROM " + UPGRADE_SCHEMA + ".users WHERE email=?",
                        Long.class,
                        UPGRADE_ADMIN);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT botties_balance FROM "
                                        + UPGRADE_SCHEMA
                                        + ".users WHERE id=?",
                                Integer.class,
                                owner))
                .isEqualTo(650);

        String insert =
                "INSERT INTO "
                        + UPGRADE_SCHEMA
                        + ".payment_cards (user_id, display_name, card_number, expiration_month, expiration_year, cvc)"
                        + " VALUES (?, ?, ?, ?, ?, ?)";
        var values = List.of(owner, "Upgrade card", "synthetic-1188", "month", "year", "test-cvc");
        jdbc.update(insert, values.toArray());
        for (int index = 0; index < values.size(); index++) {
            Object[] missing = values.toArray();
            missing[index] = null;
            assertThatThrownBy(() -> jdbc.update(insert, missing))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasRootCauseInstanceOf(SQLException.class);
        }
        assertThatThrownBy(
                        () ->
                                jdbc.update(
                                        insert,
                                        Long.MAX_VALUE,
                                        "Card",
                                        "number",
                                        "month",
                                        "year",
                                        "cvc"))
                .isInstanceOf(DataIntegrityViolationException.class);
        jdbc.update("DELETE FROM " + UPGRADE_SCHEMA + ".users WHERE id=?", owner);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM " + UPGRADE_SCHEMA + ".payment_cards",
                                Long.class))
                .isZero();
    }

    @Test
    void registersSignsInAndRunsTheReleaseFlowThroughCommittedHttpResponses() throws Exception {
        var browser = new MockHttpSession();
        String email = email();
        var registered =
                json(
                        write(
                                browser,
                                post("/api/v1/auth/register")
                                        .contentType(JSON)
                                        .content(
                                                mapper.writeValueAsString(
                                                        Map.of(
                                                                "email",
                                                                email,
                                                                "password",
                                                                PASSWORD,
                                                                "passwordConfirmation",
                                                                PASSWORD)))),
                        201);
        assertThat(registered.get("bottiesBalance").asInt()).isEqualTo(150);
        var login =
                write(
                        browser,
                        post("/api/v1/auth/login")
                                .contentType(JSON)
                                .content(
                                        mapper.writeValueAsString(
                                                Map.of("email", email, "password", PASSWORD))));
        assertThat(json(login, 200).get("bottiesBalance").asInt()).isEqualTo(150);
        var signedIn = (MockHttpSession) login.getRequest().getSession(false);

        var first = saveCard(signedIn, "First test card", "synthetic-first-0111");
        var second = saveCard(signedIn, "Second test card", "synthetic-second-0222");
        String selected = second.get("id").asString();
        var edited =
                json(
                        write(
                                signedIn,
                                patch(CARDS + "/" + selected)
                                        .contentType(MERGE_PATCH)
                                        .content(
                                                """
                        {"displayName":"Updated test card","cardNumber":"synthetic-updated-0444","expirationYear":"later"}
                        """)),
                        200);
        assertThat(edited.get("maskedCardNumber").asString()).isEqualTo("****0444");
        assertThat(edited.get("expirationYear").asString()).isEqualTo("later");
        assertThat(cardSecret(Long.parseLong(selected), "cvc")).isEqualTo("cvc-fixture");
        assertThat(cardSecret(Long.parseLong(selected), "card_number"))
                .isEqualTo("synthetic-updated-0444");

        var result = buy(signedIn, "botties-500", selected);
        assertThat(json(result, 200))
                .isEqualTo(
                        mapper.readTree(
                                """
                {"creditedBotties":500,"bottiesBalance":650}
                """));
        assertThat(balance(signedIn)).isEqualTo(650);
        var page =
                json(
                        http.perform(
                                        get(CARDS)
                                                .session(signedIn)
                                                .param("pageSize", "1")
                                                .param("sort", "-id"))
                                .andReturn(),
                        200);
        assertThat(page.get("items").get(0).get("displayName").asString())
                .isEqualTo("Updated test card");
        assertThat(page.get("hasNext").asBoolean()).isTrue();

        var reloaded = json(http.perform(get(CARDS).session(signedIn)).andReturn(), 200);
        assertThat(reloaded.get("items"))
                .extracting(card -> card.get("id").asString())
                .containsExactly(first.get("id").asString(), selected);
        var hugeOffset =
                json(
                        http.perform(
                                        get(CARDS)
                                                .session(signedIn)
                                                .param("page", "2147483647")
                                                .param("pageSize", "100"))
                                .andReturn(),
                        200);
        assertThat(hugeOffset.get("items").size()).isZero();
        assertThat(hugeOffset.get("hasNext").asBoolean()).isFalse();

        assertThat(write(signedIn, delete(CARDS + "/" + selected)).getResponse().getStatus())
                .isEqualTo(204);
        var missing = json(buy(signedIn, "botties-500", selected), 404);
        assertThat(missing.get("code").asString()).isEqualTo("payment_card_not_found");
        assertThat(
                        json(
                                http.perform(get(CARDS + "/" + selected).session(signedIn))
                                        .andReturn(),
                                404))
                .isEqualTo(missing);
        assertThat(
                        json(
                                write(
                                        signedIn,
                                        patch(CARDS + "/" + selected)
                                                .contentType(MERGE_PATCH)
                                                .content("{}")),
                                404))
                .isEqualTo(missing);
        assertThat(json(write(signedIn, delete(CARDS + "/" + selected)), 404)).isEqualTo(missing);
        assertThat(balance(signedIn)).isEqualTo(650);
        assertThat(json(http.perform(get(CARDS).session(signedIn)).andReturn(), 200).get("items"))
                .extracting(card -> card.get("id").asString())
                .containsExactly(first.get("id").asString());
    }

    @Test
    void keepsCardsOwnerScopedForUsersAndAdministratorsAndRollsBackCredit() throws Exception {
        long owner = fixtureUser(email()).getId();
        long other = fixtureUser(email()).getId();
        long admin =
                jdbc.queryForObject(
                        "SELECT id FROM " + SCHEMA + ".users WHERE is_admin=true", Long.class);
        long card = cardFor(owner);
        for (long caller : List.of(other, admin)) {
            var callerSession = session(caller);
            assertThat(
                            json(http.perform(get(CARDS).session(callerSession)).andReturn(), 200)
                                    .get("items")
                                    .size())
                    .isZero();
            assertThat(
                            json(buy(callerSession, "botties-200", Long.toString(card)), 404)
                                    .get("code")
                                    .asString())
                    .isEqualTo("payment_card_not_found");
        }
        new TransactionTemplate(transactions)
                .executeWithoutResult(
                        status -> {
                            assertThat(purchase(owner, "botties-200", card).bottiesBalance())
                                    .isEqualTo(350);
                            status.setRollbackOnly();
                        });
        assertThat(balance(session(owner))).isEqualTo(150);
        jdbc.update(
                "UPDATE " + SCHEMA + ".users SET botties_balance=? WHERE id=?",
                Integer.MAX_VALUE - 200,
                owner);
        assertThat(purchase(owner, "botties-200", card).bottiesBalance())
                .isEqualTo(Integer.MAX_VALUE);
        assertThat(
                        json(buy(session(owner), "botties-200", Long.toString(card)), 409)
                                .get("code")
                                .asString())
                .isEqualTo("botties_balance_overflow");
        assertThat(balance(session(owner))).isEqualTo(Integer.MAX_VALUE);
    }

    @Test
    void serializesConcurrentPurchasesOnTheLatestBalance() throws Exception {
        long owner = fixtureUser(email()).getId();
        long card = cardFor(owner);
        var result =
                afterRowWait(
                        () -> purchase(owner, "botties-200", card),
                        () -> purchase(owner, "botties-500", card));
        assertThat(result).isEqualTo(new PurchaseResult(500, 850));
        assertThat(balance(session(owner))).isEqualTo(850);
    }

    @Test
    void mergesConcurrentCardEditsAgainstTheLatestCommittedCard() throws Exception {
        long owner = fixtureUser(email()).getId();
        long card = cardFor(owner);
        var combined =
                afterRowWait(
                        () ->
                                payments.edit(
                                        owner,
                                        card,
                                        new CardFields("Renamed", null, null, null, null)),
                        () ->
                                payments.edit(
                                        owner,
                                        card,
                                        new CardFields(null, "synthetic-0666", null, null, null)));
        assertThat(combined.displayName()).isEqualTo("Renamed");
        assertThat(combined.maskedCardNumber()).isEqualTo("****0666");
        assertThat(payments.get(owner, card)).isEqualTo(combined);
    }

    @Test
    void keepsSignInRewardAndPurchaseCredits() throws Exception {
        String email = email();
        long owner = fixtureUser(email).getId();
        long card = cardFor(owner);
        var signedIn =
                afterRowWait(
                        () -> purchase(owner, "botties-200", card),
                        () -> accounts.signIn(email, PASSWORD));
        assertThat(signedIn.bottiesBalance()).isEqualTo(400);
        assertThat(balance(session(owner))).isEqualTo(400);
    }

    @Test
    void deductsTheChatReplyFromTheBalanceAfterAnOverlappingPurchase() throws Exception {
        long owner = fixtureUser(email()).getId();
        long card = cardFor(owner);
        var settings =
                new BotSettings(
                        "Payment race bot", "", "Synthetic prompt", "Professional", null, true);
        var published = new Bot(owner, settings);
        published.update(settings);
        long bot = Long.parseLong(bots.save(published).details().id());
        long model =
                models.save(
                                new Model(
                                        new ModelSettings(
                                                new Connection(
                                                        URI.create("http://127.0.0.1:11434/unused"),
                                                        "",
                                                        "payment-test-model"),
                                                15,
                                                null,
                                                null)))
                        .getId();
        var providerEntered = new CompletableFuture<Void>();
        var providerRelease = new CountDownLatch(1);
        when(provider.complete(any(), any()))
                .thenAnswer(
                        call -> {
                            providerEntered.complete(null);
                            assertThat(providerRelease.await(10, TimeUnit.SECONDS)).isTrue();
                            return "Synthetic reply";
                        });
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var send =
                    CompletableFuture.supplyAsync(
                            () -> chat.send(owner, bot, model, "Synthetic message"), executor);
            send.whenComplete(
                    (result, failure) -> {
                        if (failure != null) {
                            providerEntered.completeExceptionally(failure);
                        }
                    });
            try {
                providerEntered.get(10, TimeUnit.SECONDS);
                var reply =
                        afterRowWait(
                                () -> purchase(owner, "botties-200", card),
                                () -> {
                                    providerRelease.countDown();
                                    return send.get(10, TimeUnit.SECONDS);
                                });
                assertThat(reply.chargedBotties()).isEqualTo(15);
                assertThat(reply.bottiesBalance()).isEqualTo(335);
            } finally {
                providerRelease.countDown();
            }
        }
        assertThat(balance(session(owner))).isEqualTo(335);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void serializesPurchasesWithDeletionOfTheSelectedCard(boolean deleteFirst) throws Exception {
        long owner = fixtureUser(email()).getId();
        long card = cardFor(owner);
        if (deleteFirst) {
            var denied =
                    afterRowWait(
                            () -> payments.delete(owner, card),
                            () -> buy(session(owner), "botties-200", Long.toString(card)));
            assertThat(json(denied, 404).get("code").asString())
                    .isEqualTo("payment_card_not_found");
        } else {
            var removed =
                    afterRowWait(
                            () -> purchase(owner, "botties-200", card),
                            () -> write(session(owner), delete(CARDS + "/" + card)));
            assertThat(removed.getResponse().getStatus()).isEqualTo(204);
        }
        assertThatThrownBy(() -> payments.get(owner, card))
                .isInstanceOfSatisfying(
                        PaymentFailure.class,
                        error ->
                                assertThat(error.reason())
                                        .isEqualTo(PaymentFailure.Reason.CARD_NOT_FOUND));
        assertThat(balance(session(owner))).isEqualTo(deleteFirst ? 150 : 350);
    }

    private <T> T afterRowWait(Runnable first, Callable<T> second) throws Exception {
        var holderPid = new CompletableFuture<Integer>();
        var release = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var firstWrite =
                    executor.submit(
                            () ->
                                    new TransactionTemplate(transactions)
                                            .executeWithoutResult(
                                                    status -> {
                                                        try {
                                                            first.run();
                                                            holderPid.complete(
                                                                    jdbc.queryForObject(
                                                                            "SELECT pg_backend_pid()",
                                                                            Integer.class));
                                                            assertThat(
                                                                            release.await(
                                                                                    10,
                                                                                    TimeUnit
                                                                                            .SECONDS))
                                                                    .isTrue();
                                                        } catch (InterruptedException error) {
                                                            Thread.currentThread().interrupt();
                                                            throw new IllegalStateException(error);
                                                        } catch (RuntimeException | Error error) {
                                                            holderPid.completeExceptionally(error);
                                                            throw error;
                                                        }
                                                    }));
            try {
                int pid = holderPid.get(10, TimeUnit.SECONDS);
                var secondWrite = executor.submit(second);
                awaitBlockedBy(pid);
                release.countDown();
                firstWrite.get(10, TimeUnit.SECONDS);
                return secondWrite.get(10, TimeUnit.SECONDS);
            } finally {
                release.countDown();
            }
        }
    }

    private void awaitBlockedBy(int holderPid) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        do {
            if (Boolean.TRUE.equals(
                    jdbc.queryForObject(
                            """
                    SELECT EXISTS (SELECT FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid)))
                    """,
                            Boolean.class,
                            holderPid))) {
                return;
            }
            Thread.sleep(10);
        } while (System.nanoTime() < deadline);
        throw new AssertionError("The competing operation did not wait for the held row lock.");
    }

    private Flyway flyway(String target) {
        var environment =
                new MockEnvironment()
                        .withProperty("BOTHUB_BOOTSTRAP_ADMIN_EMAIL", UPGRADE_ADMIN)
                        .withProperty("BOTHUB_BOOTSTRAP_ADMIN_PASSWORD", PASSWORD);
        return Flyway.configure()
                .dataSource(JDBC_URL, DATABASE_USER, DATABASE_PASSWORD)
                .schemas(UPGRADE_SCHEMA)
                .target(target)
                .callbacks(new BootstrapAdministrator(environment, passwords))
                .load();
    }

    private User fixtureUser(String email) {
        return users.save(
                new User(email, "Synthetic test user", passwords.encode(PASSWORD), Instant.EPOCH));
    }

    private static String email() {
        return "payments-" + UUID.randomUUID() + "@example.test";
    }

    private long cardFor(long userId) {
        return Long.parseLong(
                payments.create(
                                userId,
                                new CardFields(
                                        "Test fixture",
                                        "synthetic-0999",
                                        "month",
                                        "year",
                                        "cvc-fixture"))
                        .id());
    }

    private PurchaseResult purchase(long userId, String packageId, long cardId) {
        return payments.purchase(userId, BottiePackages.find(packageId).orElseThrow(), cardId);
    }

    private String cardSecret(long cardId, String column) {
        return jdbc.queryForObject(
                "SELECT " + column + " FROM " + SCHEMA + ".payment_cards WHERE id=?",
                String.class,
                cardId);
    }

    private JsonNode saveCard(MockHttpSession session, String name, String number)
            throws Exception {
        var created =
                write(
                        session,
                        post(CARDS)
                                .contentType(JSON)
                                .content(
                                        mapper.writeValueAsString(
                                                Map.of(
                                                        "displayName",
                                                        name,
                                                        "cardNumber",
                                                        number,
                                                        "expirationMonth",
                                                        "month",
                                                        "expirationYear",
                                                        "year",
                                                        "cvc",
                                                        "cvc-fixture"))));
        var card = json(created, 201);
        assertThat(created.getResponse().getHeader("Location"))
                .isEqualTo(CARDS + "/" + card.get("id").asString());
        return card;
    }

    private MvcResult buy(MockHttpSession session, String packageId, String cardId)
            throws Exception {
        return write(
                session,
                post(PURCHASES)
                        .contentType(JSON)
                        .content(
                                mapper.writeValueAsString(
                                        Map.of("packageId", packageId, "paymentCardId", cardId))));
    }

    private int balance(MockHttpSession session) throws Exception {
        return json(http.perform(get(ACCOUNT).session(session)).andReturn(), 200)
                .get("bottiesBalance")
                .asInt();
    }

    private static MockHttpSession session(long id) {
        var session = new MockHttpSession();
        session.setAttribute(
                HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
                new SecurityContextImpl(
                        UsernamePasswordAuthenticationToken.authenticated(id, null, List.of())));
        return session;
    }

    private MvcResult write(MockHttpSession session, MockHttpServletRequestBuilder request)
            throws Exception {
        var token =
                json(http.perform(get("/api/v1/auth/csrf-token").session(session)).andReturn(), 200)
                        .get("token")
                        .asString();
        return http.perform(request.session(session).header("X-CSRF-TOKEN", token)).andReturn();
    }

    private JsonNode json(MvcResult result, int status) throws Exception {
        var response = result.getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
        return mapper.readTree(response.getContentAsByteArray());
    }
}
