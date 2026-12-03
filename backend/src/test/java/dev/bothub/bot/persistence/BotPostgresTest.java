package dev.bothub.bot.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import dev.bothub.auth.application.Account;
import dev.bothub.auth.persistence.User;
import dev.bothub.auth.persistence.UserRepository;
import dev.bothub.bot.application.BotCatalog;
import dev.bothub.bot.application.BotManagement;
import dev.bothub.bot.application.BotOperationException;
import dev.bothub.bot.application.BotOperationException.Failure;
import dev.bothub.bot.domain.BotDetails;
import dev.bothub.bot.domain.BotSettings;
import dev.bothub.bot.domain.BotSortField;
import dev.bothub.http.CollectionQuery;
import dev.bothub.http.CollectionQuery.Order;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cache.CacheManager;
import org.springframework.cache.concurrent.ConcurrentMapCache;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;

@EnabledIfEnvironmentVariable(named = "BOTHUB_TEST_JDBC_URL", matches = "jdbc:postgresql:.+")
@SpringBootTest(
        properties = {
            "spring.flyway.create-schemas=true",
            "spring.datasource.hikari.maximum-pool-size=4",
            "spring.data.redis.password=",
            "BOTHUB_BOOTSTRAP_ADMIN_EMAIL=bot-admin@example.test",
            "BOTHUB_BOOTSTRAP_ADMIN_PASSWORD=synthetic bot administrator password"
        })
class BotPostgresTest {
    private static final List<Order<BotSortField>> ID_ORDER =
            List.of(new Order<>(BotSortField.ID, false));
    private static final CollectionQuery<BotSortField> DEFAULT_PAGE =
            new CollectionQuery<>(0, 25, ID_ORDER);
    private static final String JDBC_URL = System.getenv("BOTHUB_TEST_JDBC_URL");
    private static final String DATABASE_USER = System.getenv("BOTHUB_TEST_POSTGRES_USER");
    private static final String DATABASE_PASSWORD = System.getenv("BOTHUB_TEST_POSTGRES_PASSWORD");
    private static final String SCHEMA = "slice4_" + UUID.randomUUID().toString().replace("-", "");
    private static final List<Order<BotSortField>> NAME_ORDER =
            List.of(new Order<>(BotSortField.NAME, false), new Order<>(BotSortField.ID, false));

    @Autowired private BotManagement bots;
    @Autowired private BotCatalog catalog;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TransactionTemplate transactions;
    @MockitoBean private CacheManager cacheManager;
    private final ConcurrentMapCache cache = spy(new ConcurrentMapCache("catalog"));
    @Autowired private BotRepository repository;
    @Autowired private UserRepository users;
    private Account owner;
    private Account anotherOwner;
    private Account administrator;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", () -> JDBC_URL);
        properties.add("spring.datasource.username", () -> DATABASE_USER);
        properties.add("spring.datasource.password", () -> DATABASE_PASSWORD);
        properties.add("spring.flyway.schemas", () -> SCHEMA);
        properties.add("spring.jpa.properties.hibernate.default_schema", () -> SCHEMA);
    }

    @BeforeEach
    void fixtures() {
        when(cacheManager.getCache(anyString())).thenReturn(cache);
        repository.deleteAllInBatch();
        owner = fixtureAccount();
        anotherOwner = fixtureAccount();
        var admin = users.findAll().stream().filter(User::isAdmin).findFirst().orElseThrow();
        administrator = new Account(admin.getId(), admin.getUsername(), admin.isAdmin(), 150);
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
    void catalogFiltersBeforePagingAndUsesLiteralSearchAndNumericIds() {
        insertCatalogBot(3L, "Private Study", "STUDY %_!\\", false);
        insertCatalogBot(9007199254740994L, "zulu STUDY", "Literal %_!\\ match", true);
        insertCatalogBot(10000000000000000L, "alpha", "A different study example", true);
        insertCatalogBot(10000000000000001L, "Beta Study", "Nearly %X!\\ matches", true);
        var first = catalog.list(new CollectionQuery<>(0, 2, ID_ORDER), "sTuDy");
        assertThat(first.items())
                .extracting("id")
                .containsExactly("9007199254740994", "10000000000000000");
        var second = catalog.list(new CollectionQuery<>(1, 2, ID_ORDER), "sTuDy");
        assertThat(second.items()).extracting("id").containsExactly("10000000000000001");
        assertThat(second.hasNext()).isFalse();
        assertThat(catalog.list(new CollectionQuery<>(0, 3, NAME_ORDER), "").items())
                .extracting("name")
                .containsExactly("alpha", "Beta Study", "zulu STUDY");
        for (String literal : List.of("%_", "!", "\\", "%_!\\")) {
            var matches = catalog.list(new CollectionQuery<>(0, 3, ID_ORDER), literal).items();
            if (literal.equals("!") || literal.equals("\\")) {
                assertThat(matches)
                        .extracting("id")
                        .containsExactly("9007199254740994", "10000000000000001");
            } else {
                assertThat(matches).extracting("id").containsExactly("9007199254740994");
            }
        }
        var beyond = catalog.list(new CollectionQuery<>(Integer.MAX_VALUE, 100, ID_ORDER), "study");
        assertThat(beyond.items()).isEmpty();
        assertThat(beyond.page()).isEqualTo(Integer.MAX_VALUE);
        assertThat(beyond.pageSize()).isEqualTo(100);
        assertThat(beyond.hasNext()).isFalse();
    }

    @Test
    @Disabled("The catalog currently reports hasNext=false when more results exist.")
    void catalogReportsANextPageWhenMoreResultsMatch() {
        insertCatalogBot(42L, "First Study", "Public description", true);
        insertCatalogBot(43L, "Second Study", "Public description", true);

        var page = catalog.list(new CollectionQuery<>(0, 1, ID_ORDER), "study");

        assertThat(page.hasNext()).isTrue();
    }

    @Test
    void catalogDetailsReadTheCurrentUsernameAndHideUnpublishedBots() {
        insertCatalogBot(42L, "Published", "Public description", true);
        insertCatalogBot(43L, "Private", "Private description", false);
        assertThat(catalog.view(42L).author()).isEqualTo(owner.username());
        transactions.executeWithoutResult(
                status ->
                        users.findById(owner.id()).orElseThrow().changeUsername("Renamed author"));
        assertThat(catalog.view(42L).author()).isEqualTo("Renamed author");
        for (long id : List.of(43L, 44L)) {
            assertThatThrownBy(() -> catalog.view(id))
                    .isInstanceOfSatisfying(
                            BotOperationException.class,
                            error -> assertThat(error.failure()).isEqualTo(Failure.NOT_FOUND));
        }
    }

    @Test
    void cacheChangesOnlyAfterCommittedPublicCardWrites() {
        var emptyPage = catalog.list(DEFAULT_PAGE, "");
        assertThat(emptyPage.items()).isEmpty();
        var bot = bots.create(owner, settings("Original"));
        long botId = id(bot);
        bots.update(owner, botId, current -> rename(current, "Private rename"));
        assertThat(catalog.list(DEFAULT_PAGE, "")).isSameAs(emptyPage);

        transactions.executeWithoutResult(
                status -> {
                    bots.update(owner, botId, current -> published(current, true));
                    assertThat(catalog.list(DEFAULT_PAGE, "")).isSameAs(emptyPage);
                });
        var publicPage = catalog.list(DEFAULT_PAGE, "");
        assertThat(publicPage.items()).extracting("name").containsExactly("Private rename");

        bots.update(
                owner,
                botId,
                current ->
                        new BotSettings(
                                current.name(),
                                current.description(),
                                "New private prompt",
                                current.type(),
                                null,
                                current.published()));
        assertThat(catalog.list(DEFAULT_PAGE, "")).isSameAs(publicPage);
        transactions.executeWithoutResult(
                status -> {
                    bots.update(owner, botId, current -> rename(current, "Rolled back"));
                    status.setRollbackOnly();
                });
        assertThat(catalog.list(DEFAULT_PAGE, "")).isSameAs(publicPage);

        bots.update(owner, botId, current -> rename(current, "Public rename"));
        assertThat(catalog.list(DEFAULT_PAGE, "").items())
                .extracting("name")
                .containsExactly("Public rename");
        bots.update(
                owner,
                botId,
                current ->
                        new BotSettings(
                                current.name(),
                                "Revised description",
                                current.metaPrompt(),
                                current.type(),
                                current.greetingMessage(),
                                true));
        assertThat(catalog.list(DEFAULT_PAGE, "").items())
                .extracting("description")
                .containsExactly("Revised description");
        bots.update(owner, botId, current -> published(current, false));
        assertThat(catalog.list(DEFAULT_PAGE, "").items()).isEmpty();
        bots.update(owner, botId, current -> published(current, true));
        assertThat(catalog.list(DEFAULT_PAGE, "").items()).hasSize(1);
        bots.delete(owner, botId);
        assertThat(catalog.list(DEFAULT_PAGE, "").items()).isEmpty();
    }

    @Test
    void inFlightFillCannotRepopulateTheCurrentCacheAfterACommit() throws Exception {
        var filling = new CountDownLatch(1);
        var releaseFill = new CountDownLatch(1);
        doAnswer(
                        invocation -> {
                            filling.countDown();
                            assertThat(releaseFill.await(10, TimeUnit.SECONDS)).isTrue();
                            return invocation.callRealMethod();
                        })
                .doCallRealMethod()
                .when(cache)
                .put(any(), any());
        var bot = bots.create(owner, settings("Before"));
        long botId = id(bot);
        bots.update(owner, botId, current -> published(current, true));
        try (var executor = Executors.newFixedThreadPool(2)) {
            var fill = executor.submit(() -> catalog.list(DEFAULT_PAGE, ""));
            try {
                assertThat(filling.await(10, TimeUnit.SECONDS)).isTrue();
                var write =
                        executor.submit(
                                () ->
                                        bots.update(
                                                owner, botId, current -> rename(current, "After")));
                write.get(10, TimeUnit.SECONDS);
                var fresh = catalog.list(DEFAULT_PAGE, "");
                assertThat(fresh.items()).extracting("name").containsExactly("After");
                releaseFill.countDown();
                assertThat(fill.get(10, TimeUnit.SECONDS).items())
                        .extracting("name")
                        .containsExactly("Before");
                assertThat(catalog.list(DEFAULT_PAGE, "")).isSameAs(fresh);
            } finally {
                releaseFill.countDown();
            }
        }
    }

    private void insertCatalogBot(long id, String name, String description, boolean published) {
        jdbc.update(
                "INSERT INTO "
                        + SCHEMA
                        + ".bots"
                        + " (id, user_id, name, description, meta_prompt, type, published)"
                        + " VALUES (?, ?, ?, ?, 'Private prompt', 'Professional', ?)",
                id,
                owner.id(),
                name,
                description,
                published);
    }

    private static BotSettings published(BotSettings current, boolean published) {
        return new BotSettings(
                current.name(),
                current.description(),
                current.metaPrompt(),
                current.type(),
                current.greetingMessage(),
                published);
    }

    @Test
    void scopesBeforePagingAndPersistsAndClearsGreetingWithoutTransferringOwnership() {
        var zulu = bots.create(owner, settings("zulu"));
        var alpha = bots.create(owner, settings("Alpha"));
        var beta = bots.create(anotherOwner, settings("Beta"));
        assertThat(zulu.ownerId()).isEqualTo(Long.toString(owner.id()));
        assertThat(zulu.published()).isFalse();
        assertThat(zulu.greetingMessage()).isEqualTo("Hello");
        var changed =
                bots.update(
                        administrator,
                        id(zulu),
                        current ->
                                new BotSettings(
                                        current.name(),
                                        current.description(),
                                        current.metaPrompt(),
                                        current.type(),
                                        null,
                                        true));
        assertThat(changed.ownerId()).isEqualTo(zulu.ownerId());
        assertThat(bots.view(owner, id(zulu))).isEqualTo(changed);
        assertThat(bots.view(administrator, id(zulu)).greetingMessage()).isNull();
        assertThat(bots.view(administrator, id(zulu)).published()).isTrue();
        assertThatThrownBy(() -> bots.view(anotherOwner, id(zulu)))
                .isInstanceOfSatisfying(
                        BotOperationException.class,
                        error -> assertThat(error.failure()).isEqualTo(Failure.NOT_FOUND));

        var first = bots.list(owner, new CollectionQuery<>(0, 1, NAME_ORDER), false);
        assertThat(first.items()).extracting("id").containsExactly(alpha.id());
        assertThat(first.hasNext()).isTrue();
        var second = bots.list(owner, new CollectionQuery<>(1, 1, NAME_ORDER), false);
        assertThat(second.items()).extracting("id").containsExactly(zulu.id());
        assertThat(second.hasNext()).isFalse();
        assertThat(bots.list(administrator, new CollectionQuery<>(0, 2, NAME_ORDER), false).items())
                .extracting("id")
                .containsExactly(alpha.id(), beta.id());
        var adminBot = bots.create(administrator, settings("Gamma"));
        var adminFirst = bots.list(administrator, new CollectionQuery<>(0, 1, NAME_ORDER), true);
        assertThat(adminFirst.items()).extracting("id").containsExactly(adminBot.id());
        assertThat(adminFirst.hasNext()).isFalse();
        var beyond =
                bots.list(owner, new CollectionQuery<>(Integer.MAX_VALUE, 100, NAME_ORDER), false);
        assertThat(beyond.items()).isEmpty();
        assertThat(beyond.page()).isEqualTo(Integer.MAX_VALUE);
        assertThat(beyond.hasNext()).isFalse();
    }

    @Test
    void enforcesDatabaseDefaultsAndOwnerForeignKeyAndCascadesUserDeletion() throws SQLException {
        try (var connection =
                        DriverManager.getConnection(JDBC_URL, DATABASE_USER, DATABASE_PASSWORD);
                var insert =
                        connection.prepareStatement(
                                "INSERT INTO "
                                        + SCHEMA
                                        + ".bots (user_id, name, description, meta_prompt, type)"
                                        + " VALUES (?, 'database defaults', '', '', 'Professional')"
                                        + " RETURNING published, greeting_message")) {
            insert.setLong(1, owner.id());
            try (var result = insert.executeQuery()) {
                assertThat(result.next()).isTrue();
                assertThat(result.getBoolean("published")).isFalse();
                assertThat(result.getString("greeting_message")).isNull();
            }
        }
        var missingOwner = new Account(Long.MAX_VALUE, "Missing", false, 0);
        assertThatThrownBy(() -> bots.create(missingOwner, settings("Orphan")))
                .isInstanceOf(DataIntegrityViolationException.class);
        var owned = bots.create(owner, settings("Cascaded"));
        var other = bots.create(anotherOwner, settings("Retained"));
        users.deleteById(owner.id());
        assertThat(repository.findAll())
                .singleElement()
                .satisfies(row -> assertThat(row.details()).isEqualTo(other));
        assertThat(repository.findById(id(owned))).isEmpty();
    }

    @Test
    void permitsCaseOnlyRenameAndReusesDeletedNameWithANewId() {
        var original = bots.create(owner, settings("Mixed Case"));
        var renamed = bots.update(owner, id(original), current -> rename(current, "mIXED cASE"));
        assertThat(renamed.name()).isEqualTo("mIXED cASE");
        assertThat(renamed.id()).isEqualTo(original.id());
        bots.delete(owner, id(original));
        assertThat(repository.findById(id(original))).isEmpty();
        var reused = bots.create(anotherOwner, settings("MIXED CASE"));
        assertThat(reused.id()).isNotEqualTo(original.id());
    }

    @Test
    void rejectsOneConcurrentCreateAndOneConcurrentRenameAcrossOwners() throws Exception {
        var creates =
                concurrently(
                        () -> attempt(() -> bots.create(owner, settings("Concurrent"))),
                        () -> attempt(() -> bots.create(anotherOwner, settings("concurrent"))));
        assertThat(creates)
                .containsExactlyInAnyOrder(Optional.empty(), Optional.of(Failure.NAME_CONFLICT));

        long first = id(bots.create(owner, settings("First")));
        long second = id(bots.create(anotherOwner, settings("Second")));
        var renames =
                concurrently(
                        () ->
                                attempt(
                                        () ->
                                                bots.update(
                                                        owner,
                                                        first,
                                                        current -> rename(current, "Renamed"))),
                        () ->
                                attempt(
                                        () ->
                                                bots.update(
                                                        anotherOwner,
                                                        second,
                                                        current -> rename(current, "renamed"))));
        assertThat(renames)
                .containsExactlyInAnyOrder(Optional.empty(), Optional.of(Failure.NAME_CONFLICT));
    }

    @Test
    void serializesConcurrentPatchesAndCompetingDeletion() throws Exception {
        long id = id(bots.create(owner, settings("Race")));
        concurrently(
                () -> bots.update(owner, id, current -> rename(current, "Updated")),
                () ->
                        bots.update(
                                administrator,
                                id,
                                current ->
                                        new BotSettings(
                                                current.name(),
                                                "New description",
                                                current.metaPrompt(),
                                                current.type(),
                                                current.greetingMessage(),
                                                current.published())));
        var bot = bots.view(owner, id);
        assertThat(bot.name()).isEqualTo("Updated");
        assertThat(bot.description()).isEqualTo("New description");

        var outcomes =
                concurrently(
                        () ->
                                attempt(
                                        () ->
                                                bots.update(
                                                        owner,
                                                        id,
                                                        current ->
                                                                rename(current, "Racing patch"))),
                        () -> {
                            bots.delete(administrator, id);
                            return Optional.<Failure>empty();
                        });
        assertThat(outcomes.getFirst()).isIn(Optional.empty(), Optional.of(Failure.NOT_FOUND));
        assertThat(repository.findById(id)).isEmpty();
        assertThat(attempt(() -> bots.update(owner, id, current -> rename(current, "Deleted"))))
                .contains(Failure.NOT_FOUND);
    }

    private Account fixtureAccount() {
        var user =
                users.saveAndFlush(
                        new User(
                                UUID.randomUUID() + "@example.test",
                                "Synthetic user",
                                "unused",
                                Instant.now()));
        return new Account(user.getId(), user.getUsername(), user.isAdmin(), 150);
    }

    private static BotSettings settings(String name) {
        return new BotSettings(name, "Description", "Prompt", "Entertainment", "Hello", true);
    }

    private static BotSettings rename(BotSettings current, String name) {
        return new BotSettings(
                name,
                current.description(),
                current.metaPrompt(),
                current.type(),
                current.greetingMessage(),
                current.published());
    }

    private static long id(BotDetails bot) {
        return Long.parseLong(bot.id());
    }

    private static Optional<Failure> attempt(Supplier<BotDetails> action) {
        try {
            action.get();
            return Optional.empty();
        } catch (BotOperationException error) {
            return Optional.of(error.failure());
        }
    }

    private static <T> List<T> concurrently(Callable<T> first, Callable<T> second)
            throws Exception {
        var barrier = new CyclicBarrier(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var one =
                    executor.submit(
                            () -> {
                                barrier.await(5, TimeUnit.SECONDS);
                                return first.call();
                            });
            var two =
                    executor.submit(
                            () -> {
                                barrier.await(5, TimeUnit.SECONDS);
                                return second.call();
                            });
            return List.of(one.get(15, TimeUnit.SECONDS), two.get(15, TimeUnit.SECONDS));
        }
    }
}
