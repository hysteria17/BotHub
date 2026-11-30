package dev.bothub.model.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import dev.bothub.model.application.ModelManagement;
import dev.bothub.model.application.ModelOperationException;
import dev.bothub.model.application.ModelOperationException.Failure;
import dev.bothub.model.domain.ModelDetails;
import dev.bothub.model.domain.ModelPageQuery;
import dev.bothub.model.domain.ModelPageQuery.Field;
import dev.bothub.model.domain.ModelPageQuery.Order;
import dev.bothub.model.domain.ModelSettings;
import dev.bothub.model.domain.ModelSettings.Connection;
import dev.bothub.observability.ApiRequestLoggingFilter;
import java.net.URI;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.ObjectMapper;

@EnabledIfEnvironmentVariable(named = "BOTHUB_TEST_JDBC_URL", matches = "jdbc:postgresql:.+")
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(
        properties = {
            "spring.flyway.create-schemas=true",
            "spring.datasource.hikari.maximum-pool-size=4",
            "spring.data.redis.password=",
            "BOTHUB_BOOTSTRAP_ADMIN_EMAIL=model-admin@example.test",
            "BOTHUB_BOOTSTRAP_ADMIN_PASSWORD=synthetic model administrator password"
        })
class ModelPostgresTest {
    private static final String JDBC_URL = System.getenv("BOTHUB_TEST_JDBC_URL");
    private static final String DATABASE_USER = System.getenv("BOTHUB_TEST_POSTGRES_USER");
    private static final String DATABASE_PASSWORD = System.getenv("BOTHUB_TEST_POSTGRES_PASSWORD");
    private static final String SCHEMA = "slice3_" + UUID.randomUUID().toString().replace("-", "");
    private static final URI BASE = URI.create("http://127.0.0.1:11434/v1");
    private static final String TOKEN = "synthetic-stored-token";
    private static final String URL = "/api/v1/models";
    private static final String CSRF = "/api/v1/auth/csrf-token";
    private static final String ACCOUNT = "/api/v1/users/me";

    @Autowired private ModelManagement models;
    @Autowired private ModelRepository repository;
    @Autowired private TransactionTemplate transactions;
    @Autowired private WebApplicationContext context;
    @Autowired private ApiRequestLoggingFilter requestLogging;
    @Autowired private FilterChainProxy securityFilters;
    @Autowired private ObjectMapper mapper;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", () -> JDBC_URL);
        properties.add("spring.datasource.username", () -> DATABASE_USER);
        properties.add("spring.datasource.password", () -> DATABASE_PASSWORD);
        properties.add("spring.flyway.schemas", () -> SCHEMA);
        properties.add("spring.jpa.properties.hibernate.default_schema", () -> SCHEMA);
    }

    @BeforeEach
    void emptyModels() {
        repository.deleteAllInBatch();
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
    void persistsSettingsAndSortsBeforePagingWithoutTruncatingLargeOffsets() {
        var zulu = models.create(1L, settings("Zulu", 0));
        var firstAlpha = models.create(1L, settings("alpha", 0));
        var beta = models.create(1L, settings("Beta", 12));
        var stored = repository.findById(id(zulu)).orElseThrow().settings();
        assertThat(stored).isEqualTo(settings("Zulu", 0));
        assertThat(zulu.hasApiToken()).isTrue();

        var order =
                List.of(
                        new Order(Field.REQUEST_COST, true),
                        new Order(Field.NAME, false),
                        new Order(Field.ID, false));
        var first = models.list(new ModelPageQuery(0, 2, order));
        assertThat(first.items()).containsExactly(beta, firstAlpha);
        assertThat(first.hasNext()).isTrue();
        var second = models.list(new ModelPageQuery(1, 2, order));
        assertThat(second.items()).containsExactly(zulu);
        assertThat(second.hasNext()).isFalse();
        var beyond = models.list(new ModelPageQuery(Integer.MAX_VALUE, 100, order));
        assertThat(beyond.items()).isEmpty();
        assertThat(beyond.page()).isEqualTo(Integer.MAX_VALUE);
        assertThat(beyond.hasNext()).isFalse();

        assertThatThrownBy(() -> models.create(1L, settings("negative", -1)))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    @Test
    void permitsCaseOnlyRenameAndReusesDeletedNameWithANewId() {
        var created = models.create(1L, settings("Mixed/Name", 1));
        long id = id(created);
        var renamed =
                models.update(1L, id, ignored -> {}, current -> rename(current, "mIXED/nAME"));
        assertThat(renamed.name()).isEqualTo("mIXED/nAME");
        assertThat(renamed.id()).isEqualTo(created.id());
        models.delete(1L, id, ignored -> {});
        assertThat(repository.findById(id)).isEmpty();

        var reused = models.create(1L, settings("MIXED/NAME", 0));
        assertThat(reused.id()).isNotEqualTo(created.id());
        assertThatThrownBy(() -> models.view(id, ignored -> {}))
                .isInstanceOfSatisfying(
                        ModelOperationException.class,
                        error -> assertThat(error.failure()).isEqualTo(Failure.NOT_FOUND));
    }

    @Test
    void rejectsOneConcurrentCreateAndOneConcurrentRename(CapturedOutput output) throws Exception {
        var creates =
                concurrently(
                        () -> attempt(() -> models.create(1L, settings("Concurrent-Synthetic", 1))),
                        () ->
                                attempt(
                                        () ->
                                                models.create(
                                                        1L, settings("concurrent-synthetic", 2))));
        assertThat(creates)
                .containsExactlyInAnyOrder(Optional.empty(), Optional.of(Failure.NAME_CONFLICT));

        long first = id(models.create(1L, settings("old-one", 1)));
        long second = id(models.create(1L, settings("old-two", 1)));
        var updates =
                concurrently(
                        () ->
                                attempt(
                                        () ->
                                                models.update(
                                                        1L,
                                                        first,
                                                        ignored -> {},
                                                        current ->
                                                                rename(
                                                                        current,
                                                                        "Rename-Synthetic"))),
                        () ->
                                attempt(
                                        () ->
                                                models.update(
                                                        1L,
                                                        second,
                                                        ignored -> {},
                                                        current ->
                                                                rename(
                                                                        current,
                                                                        "rename-synthetic"))));
        assertThat(updates)
                .containsExactlyInAnyOrder(Optional.empty(), Optional.of(Failure.NAME_CONFLICT));
        assertThat(output.getAll())
                .doesNotContain(
                        "Concurrent-Synthetic",
                        "concurrent-synthetic",
                        "Rename-Synthetic",
                        "rename-synthetic",
                        TOKEN);
    }

    @Test
    void serializesConcurrentPatchesAndCompetingDeletion() throws Exception {
        long id = id(models.create(1L, settings("patch-race", 1)));
        concurrently(
                () ->
                        models.update(
                                1L,
                                id,
                                ignored -> {},
                                current ->
                                        new ModelSettings(
                                                current.connection(),
                                                8,
                                                current.providerName(),
                                                current.description())),
                () ->
                        models.update(
                                1L,
                                id,
                                ignored -> {},
                                current ->
                                        new ModelSettings(
                                                current.connection(),
                                                current.requestCostBotties(),
                                                null,
                                                "edited description")));
        var row = repository.findById(id).orElseThrow().settings();
        assertThat(row.requestCostBotties()).isEqualTo(8);
        assertThat(row.providerName()).isNull();
        assertThat(row.description()).isEqualTo("edited description");
        assertThat(row.connection().apiToken()).isEqualTo(TOKEN);

        var outcomes =
                concurrently(
                        () ->
                                attempt(
                                        () ->
                                                models.update(
                                                        1L,
                                                        id,
                                                        ignored -> {},
                                                        current ->
                                                                rename(current, "patched-race"))),
                        () -> {
                            models.delete(1L, id, ignored -> {});
                            return Optional.<Failure>empty();
                        });
        assertThat(outcomes.getFirst()).isIn(Optional.empty(), Optional.of(Failure.NOT_FOUND));
        assertThat(repository.findById(id)).isEmpty();
    }

    @Test
    void neverLogsSuccessForRolledBackChanges(CapturedOutput output) {
        long id = id(models.create(1L, settings("committed", 1)));
        transactions.executeWithoutResult(
                status -> {
                    models.create(1L, settings("rolled back", 1));
                    models.update(1L, id, ignored -> {}, current -> rename(current, "transient"));
                    models.delete(1L, id, ignored -> {});
                    status.setRollbackOnly();
                });
        assertThat(output.getAll().lines().filter(line -> line.contains("model_created")))
                .hasSize(1);
        assertThat(output.getAll()).doesNotContain("model_updated", "model_deleted");
        assertThat(repository.findAll())
                .singleElement()
                .satisfies(
                        row ->
                                assertThat(row.settings().connection().name())
                                        .isEqualTo("committed"));
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "BOTHUB_TEST_OLLAMA_MODEL", matches = ".+")
    void testsRealOllamaAndRunsAdministratorLifecycleThroughMockMvc(CapturedOutput output)
            throws Exception {
        var http =
                MockMvcBuilders.webAppContextSetup(context)
                        .addFilters(requestLogging, securityFilters)
                        .build();
        var session = new MockHttpSession();
        var csrf = http.perform(get(CSRF).session(session)).andReturn();
        var login =
                http.perform(
                                post("/api/v1/auth/login")
                                        .session(session)
                                        .header("X-CSRF-TOKEN", json(csrf).get("token").asString())
                                        .contentType("application/json")
                                        .content(
                                                """
                        {"email":"model-admin@example.test","password":"synthetic model administrator password"}
                        """))
                        .andReturn();
        assertThat(login.getResponse().getStatus()).isEqualTo(200);
        int balance = json(login).get("bottiesBalance").asInt();
        csrf = http.perform(get(CSRF).session(session)).andReturn();
        String auth = json(csrf).get("token").asString();
        String tag = System.getenv("BOTHUB_TEST_OLLAMA_MODEL");
        var body =
                mapper.createObjectNode()
                        .put("apiBaseUrl", BASE.toString())
                        .put("apiToken", "")
                        .put("name", tag);

        var tested =
                http.perform(
                                post(URL + "/test-connection")
                                        .session(session)
                                        .header("X-CSRF-TOKEN", auth)
                                        .contentType("application/json")
                                        .content(mapper.writeValueAsString(body)))
                        .andReturn();
        assertThat(tested.getResponse().getStatus())
                .withFailMessage(
                        "Connection response: %s", tested.getResponse().getContentAsString())
                .isEqualTo(200);
        assertThat(repository.count()).isZero();
        body.put("requestCostBotties", 3);
        var created =
                http.perform(
                                post(URL)
                                        .session(session)
                                        .header("X-CSRF-TOKEN", auth)
                                        .contentType("application/json")
                                        .content(mapper.writeValueAsString(body)))
                        .andReturn();
        assertThat(created.getResponse().getStatus()).isEqualTo(201);

        var duplicate =
                http.perform(
                                post(URL)
                                        .session(session)
                                        .header("X-CSRF-TOKEN", auth)
                                        .contentType("application/json")
                                        .content(mapper.writeValueAsString(body)))
                        .andReturn();
        assertThat(duplicate.getResponse().getStatus()).isEqualTo(409);
        assertThat(json(duplicate).get("code").asString()).isEqualTo("model_name_already_exists");

        String path = created.getResponse().getHeader("Location");
        var listed = http.perform(get(URL).session(session)).andReturn();
        assertThat(json(listed).get("items").get(0)).isEqualTo(json(created));
        var opened = http.perform(get(path).session(session)).andReturn();
        assertThat(json(opened)).isEqualTo(json(created));
        var edited =
                http.perform(
                                patch(path)
                                        .session(session)
                                        .header("X-CSRF-TOKEN", auth)
                                        .contentType("application/merge-patch+json")
                                        .content("{\"requestCostBotties\":7}"))
                        .andReturn();
        assertThat(edited.getResponse().getStatus()).isEqualTo(200);
        assertThat(json(edited).get("requestCostBotties").asInt()).isEqualTo(7);
        var deleted =
                http.perform(delete(path).session(session).header("X-CSRF-TOKEN", auth))
                        .andReturn();
        assertThat(deleted.getResponse().getStatus()).isEqualTo(204);
        assertThat(repository.count()).isZero();
        assertThat(json(http.perform(get(URL).session(session)).andReturn()).get("items").isEmpty())
                .isTrue();
        assertThat(
                        json(http.perform(get(ACCOUNT).session(session)).andReturn())
                                .get("bottiesBalance")
                                .asInt())
                .isEqualTo(balance);
        assertThat(output.getAll().lines())
                .anySatisfy(
                        line ->
                                assertThat(line)
                                        .contains(
                                                "model_connection_test_succeeded",
                                                tested.getResponse().getHeader("X-Request-ID")));
        assertThat(output.getAll().lines())
                .anySatisfy(
                        line ->
                                assertThat(line)
                                        .contains(
                                                "model_deleted",
                                                deleted.getResponse().getHeader("X-Request-ID")));
    }

    private static ModelSettings settings(String name, int cost) {
        return new ModelSettings(
                new Connection(BASE, TOKEN, name),
                cost,
                "Synthetic provider",
                "Synthetic description");
    }

    private static ModelSettings rename(ModelSettings current, String name) {
        var connection = current.connection();
        return new ModelSettings(
                new Connection(connection.apiBaseUrl(), connection.apiToken(), name),
                current.requestCostBotties(),
                current.providerName(),
                current.description());
    }

    private tools.jackson.databind.JsonNode json(MvcResult result) {
        return mapper.readTree(result.getResponse().getContentAsByteArray());
    }

    private static long id(ModelDetails model) {
        return Long.parseLong(model.id());
    }

    private static Optional<Failure> attempt(Supplier<ModelDetails> action) {
        try {
            action.get();
            return Optional.empty();
        } catch (ModelOperationException error) {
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
