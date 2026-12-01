package dev.bothub.auth.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import dev.bothub.auth.application.Account;
import dev.bothub.auth.application.AccountAuthentication;
import dev.bothub.auth.application.EmailAlreadyRegisteredException;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;

@EnabledIfEnvironmentVariable(named = "BOTHUB_TEST_JDBC_URL", matches = "jdbc:postgresql:.+")
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = {
            "spring.flyway.create-schemas=true",
            "spring.datasource.hikari.maximum-pool-size=4",
            "spring.data.redis.password=",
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

    @Autowired private AccountAuthentication accounts;
    @Autowired private UserRepository users;
    @Autowired private TransactionTemplate transactions;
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
